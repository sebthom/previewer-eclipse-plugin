/*
 * SPDX-FileCopyrightText: © Sebastian Thomschke and contributors.
 * SPDX-FileContributor: Sebastian Thomschke
 * SPDX-License-Identifier: EPL-2.0
 * SPDX-ArtifactOfProjectHomePage: https://github.com/sebthom/previewer-eclipse-plugin
 */
package de.sebthom.eclipse.previewer.renderer.html;

import static net.sf.jstuff.core.validation.NullAnalysisHelper.*;

import java.io.IOException;
import java.net.URI;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CompletionStage;
import java.util.regex.Pattern;

import org.apache.commons.lang3.SystemUtils;
import org.eclipse.core.runtime.CoreException;
import org.eclipse.core.runtime.IConfigurationElement;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jface.util.IPropertyChangeListener;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.ui.PlatformUI;

import de.sebthom.eclipse.commons.ui.UI;
import de.sebthom.eclipse.previewer.Constants;
import de.sebthom.eclipse.previewer.Plugin;
import de.sebthom.eclipse.previewer.api.ContentSource;
import de.sebthom.eclipse.previewer.api.HtmlPreviewRenderer;
import de.sebthom.eclipse.previewer.api.OutlineEntry;
import de.sebthom.eclipse.previewer.api.PreviewRenderer;
import de.sebthom.eclipse.previewer.cache.RenderCache;
import de.sebthom.eclipse.previewer.cache.RenderCacheByLastModified;
import de.sebthom.eclipse.previewer.cache.RenderCacheUsingSourceContentHash;
import de.sebthom.eclipse.previewer.prefs.PluginPreferences;
import de.sebthom.eclipse.previewer.renderer.PreviewRendererExtension;
import de.sebthom.eclipse.previewer.ui.BrowserWrapper;
import de.sebthom.eclipse.previewer.util.MiscUtils;
import de.sebthom.eclipse.previewer.util.StringUtils;
import net.sf.jstuff.core.collection.LRUMap;
import net.sf.jstuff.core.collection.tuple.Tuple2;
import net.sf.jstuff.core.functional.ThrowingFunction;

/**
 * Selects contributed HTML renderers, caches their output, and displays generated or passthrough content in one browser.
 *
 * @author Sebastian Thomschke
 */
public class ExtensibleHtmlPreviewRenderer implements PreviewRenderer {

   private static final Pattern HTML_TITLE_TAG_PATTERN = Pattern.compile("<title(?:\\s|>)", Pattern.CASE_INSENSITIVE);

   @FunctionalInterface
   public interface LocalFileLinkHandler {
      /**
       * @param path existing local file path resolved from the clicked browser link
       * @param target file URI for {@code path}, with any URI fragment removed
       * @return true if the target was handled and browser navigation should be cancelled
       */
      boolean openLocalFileLink(Path path, URI target);
   }

   private static final class PageState {
      Tuple2<Integer, Integer> scrollPos = Tuple2.create(0, 0);
      float zoomLevel = 1.0f;
   }

   private static final Path RENDER_CACHE_ROOT = SystemUtils.getJavaIoTmpDir().toPath().resolve(Plugin.PLUGIN_ID);

   private LRUMap<String, PageState> pageStates = new LRUMap<>(500);
   private @Nullable String currentPageStateKey;

   private final RenderCache renderCacheOfEditors = new RenderCacheUsingSourceContentHash("render_cache_editors");
   private final RenderCache renderCacheOfFiles = new RenderCacheByLastModified("render_cache_files");

   private final List<PreviewRendererExtension<HtmlPreviewRenderer>> renderers = new ArrayList<>();
   private PreviewRendererExtension<HtmlPreviewRenderer> passthroughHtmlRenderer = lateNonNull();
   private PreviewRendererExtension<HtmlPreviewRenderer> passthroughXmlRenderer = lateNonNull();

   private BrowserWrapper browser = lateNonNull();
   private @Nullable LocalFileLinkHandler localFileLinkHandler;
   private @Nullable Path currentRenderedContentPath;
   private final OutlinePageCache outlinePages = new OutlinePageCache(RENDER_CACHE_ROOT.resolve("outline_pages"));
   private OutlinePageCache.@Nullable Page outlinePage;
   private final IPropertyChangeListener onPreferenceChanged = event -> {
      if (PluginPreferences.PREF_OPEN_WEB_LINKS_EXTERNALLY.equals(event.getProperty())) {
         // The event arrives on the thread that changed the value. Read the value on the UI thread, where updates apply in
         // order, so a delayed update cannot restore an outdated value.
         UI.run(() -> browser.setWebLinksEnabled(PluginPreferences.isOpenWebLinksExternally()));
      }
   };

   private void loadRenderersFromExtensionPoints() {
      for (final IConfigurationElement ce : Plugin.getExtensionConfigurations(Constants.EXTENSION_POINT_RENDERERS)) {
         final String extensionName = ce.getName();
         if ("htmlPreviewRenderer".equals(extensionName)) {
            try {
               renderers.add(new PreviewRendererExtension<>(ce));
            } catch (final LinkageError | CoreException ex) {
               Plugin.log().error(ex);
            }
         }
      }

      passthroughHtmlRenderer = renderers.stream().filter(r -> r.renderer instanceof HtmlFilePreviewRenderer).findFirst().get();
      renderers.remove(passthroughHtmlRenderer);

      passthroughXmlRenderer = renderers.stream().filter(r -> r.renderer instanceof XmlPreviewRenderer).findFirst().get();
      renderers.remove(passthroughXmlRenderer);
   }

   @Override
   public void init(final Composite parent) {
      // Created first: it is the step most likely to fail, for example without a WebView2 runtime, and nothing needs
      // releasing yet at that point.
      browser = new BrowserWrapper(parent);
      browser.setRetiredPageCheck((current, target) -> outlinePages.isRetiredPage(current, target, browser::isSameDocument));
      // Native navigation includes automatic frame loads; only link activation may open an external web browser.
      browser.setShouldOverrideNavigation(this::tryOpenLocalFileLink);
      // Link targets are parsed leniently, so the current location must be too. Otherwise, the same-document check sees no
      // current document on a page whose URL java.net.URI rejects, and its anchors would open externally.
      browser.setWebLinkHandler((target, location) -> LinkNavigation.handle(target, MiscUtils.toBrowserURI(browser.getUrl()),
         PluginPreferences.isOpenWebLinksExternally(), checkedTarget -> openExternalWebLink(location)));
      loadRenderersFromExtensionPoints();
      // Registered last: the host does not call dispose() if init() fails, and the global preference store must never
      // retain a preview that failed to open.
      PluginPreferences.addListener(onPreferenceChanged);
      // Apply the value only after registering: a change from another thread before registration would otherwise be lost.
      browser.setWebLinksEnabled(PluginPreferences.isOpenWebLinksExternally());
   }

   /**
    * @param location an HTTP(S) location as the embedded browser serialized it, already checked through its parsed URI
    */
   private void openExternalWebLink(final String location) {
      try {
         // Launch the location as clicked rather than the parsed URI. Parsing may percent-encode characters such as a '|' in
         // the fragment, and pages read location.hash without decoding it, so client-side routing could change.
         // java.net.URL accepts these characters as they are.
         PlatformUI.getWorkbench().getBrowserSupport().getExternalBrowser().openURL(new URL(location));
      } catch (final CoreException | IOException ex) {
         // Keep the preview visible even if the external browser could not be opened.
         Plugin.log().error(ex);
      }
   }

   private boolean tryOpenLocalFileLink(final URI target) {
      final Path path = toRegularFilePath(target);
      if (path == null)
         return false;

      final boolean internalNavigation = isInternalNavigation(path);
      final boolean sameDocumentNavigation = isSameDocumentNavigation(target, path);
      if (internalNavigation || sameDocumentNavigation || isRenderCachePath(path))
         return false;

      final URI targetWithoutFragment = path.toUri();
      final var handler = localFileLinkHandler;
      return handler != null && handler.openLocalFileLink(path, targetWithoutFragment);
   }

   private boolean isInternalNavigation(final Path target) {
      final var currentRenderedContentPath = this.currentRenderedContentPath;
      if (currentRenderedContentPath == null)
         return false;

      // SWT/WebView can report more than one navigation event for the generated preview page. Keep treating the current
      // rendered output as an internal page load so it is never opened as a linked file editor.
      return currentRenderedContentPath.equals(target);
   }

   private static @Nullable Path toRegularFilePath(final URI target) {
      if (!"file".equalsIgnoreCase(target.getScheme()))
         return null;

      try {
         final Path path = Path.of(MiscUtils.withoutFragment(target));
         if (!Files.isRegularFile(path))
            return null;
         return toCanonicalPath(path);
      } catch (final RuntimeException ex) {
         return null;
      }
   }

   private static boolean isRenderCachePath(final Path path) {
      return path.startsWith(toCanonicalPath(RENDER_CACHE_ROOT));
   }

   private static Path toCanonicalPath(final Path path) {
      final Path absolutePath = path.toAbsolutePath().normalize();
      try {
         return absolutePath.toRealPath();
      } catch (final IOException ex) {
         return absolutePath;
      }
   }

   private boolean isSameDocumentNavigation(final URI target, final Path targetPath) {
      final URI current = MiscUtils.toURI(browser.getUrl());
      if (current == null)
         return false;

      final Path currentPath = toRegularFilePath(current);
      if (currentPath != null)
         return currentPath.equals(targetPath);

      return browser.isSameDocument(current, target);
   }

   /**
    * Sets the handler used when a clicked link in rendered HTML resolves to an existing local file.
    * <p>
    * This renderer handles the browser-specific work first: internal preview page loads and same-document anchors are
    * ignored, then this class accepts only {@code file:} links, strips URI fragments, converts the target to a
    * {@link Path}, and verifies that it is a regular file. The handler only decides what Eclipse should do with that
    * resolved local file.
    */
   public void setLocalFileLinkHandler(final @Nullable LocalFileLinkHandler localFileLinkHandler) {
      this.localFileLinkHandler = localFileLinkHandler;
   }

   @Override
   public void dispose() {
      PluginPreferences.removeListener(onPreferenceChanged);
      try {
         // The list stays unmodified: a render already running on a background thread may still be iterating it.
         renderers.forEach(ext -> MiscUtils.disposeOrLog(ext.renderer));
         MiscUtils.disposeOrLog(passthroughHtmlRenderer.renderer);
         MiscUtils.disposeOrLog(passthroughXmlRenderer.renderer);
      } finally {
         try {
            browser.dispose();
         } finally {
            outlinePages.close();
         }
      }
   }

   @Override
   public @Nullable List<OutlineEntry> getOutline() {
      final var page = outlinePage;
      return page == null ? null : page.computeOutline();
   }

   @Override
   public void revealOutlineEntry(final String targetId) {
      browser.scrollToElement(targetId);
   }

   @Override
   public float getZoom() {
      final var pageStateKey = currentPageStateKey;
      if (pageStateKey == null)
         return 1.0f;
      final var pageState = pageStates.get(pageStateKey);
      return pageState == null ? 1.0f : pageState.zoomLevel;
   }

   private PageState getOrCreatePageState(final String pageStateKey) {
      // TODO: Map.computeIfAbsent has a nullable return contract, but this mapping function always creates a PageState.
      return asNonNull(pageStates.computeIfAbsent(pageStateKey, key -> new PageState()));
   }

   @Override
   public synchronized void setZoom(final float level) {
      final var pageStateKey = currentPageStateKey;
      if (pageStateKey != null) {
         final var pageState = getOrCreatePageState(pageStateKey);
         pageState.zoomLevel = level;
         browser.setZoom(level);
      }
   }

   static boolean onPageLoad(final CompletionStage<@Nullable Void> load, final Runnable onLoaded) throws IOException {
      // SWT can reject a URL immediately. Surface that failure before publishing an outline, without waiting for the page.
      try {
         load.toCompletableFuture().getNow(null);
      } catch (final CancellationException ex) {
         return false;
      } catch (final CompletionException ex) {
         throw new IOException(ex.getCause());
      }
      load.thenRun(onLoaded);
      return true;
   }

   private synchronized boolean navigateTo(final ContentSource source, final Path renderedContentPath, final boolean enableSvgSaving)
         throws IOException {
      final var pageStateKey = currentPageStateKey;
      if (pageStateKey != null) {
         final var pageState = pageStates.get(pageStateKey);
         if (pageState != null) {
            pageState.scrollPos = browser.getScrollPos();
         }
      }

      final var targetKey = source.path().toString();
      final var pageState = getOrCreatePageState(targetKey);
      // The local link handler can run inside setUrl, before the browser reports whether it accepted the navigation.
      final var previousPath = currentRenderedContentPath;
      currentRenderedContentPath = toCanonicalPath(renderedContentPath);
      boolean accepted = false;
      try {
         accepted = onPageLoad(browser.navigateTo(renderedContentPath, enableSvgSaving), () -> {
            outlinePages.loaded(renderedContentPath);
            if (pageState.zoomLevel != 1.0f) {
               browser.setZoom(pageState.zoomLevel);
            }
            if (pageState.scrollPos.get1() > 0 || pageState.scrollPos.get2() > 0) {
               browser.setScrollPos(pageState.scrollPos);
            }
         });
         return accepted;
      } finally {
         if (accepted) {
            currentPageStateKey = targetKey;
         } else {
            currentRenderedContentPath = previousPath;
         }
      }
   }

   @Override
   public boolean render(final ContentSource source, final boolean forceCacheUpdate) throws IOException {
      return render(source, forceCacheUpdate, true);
   }

   /**
    * The Preview view has no outline consumer and can keep using the shared render caches.
    */
   public boolean render(final ContentSource source, final boolean forceCacheUpdate, final boolean withOutline) throws IOException {
      outlinePage = null;
      final var path = source.path();
      final var renderCache = source.isSynced() ? renderCacheOfFiles : renderCacheOfEditors;

      for (final var rendererExt : renderers) {
         if (!rendererExt.supports(source))
            continue;
         final var renderer = rendererExt.renderer;
         final ThrowingFunction<ContentSource, CharSequence, IOException> renderHtml = input -> {
            final var html = new StringBuilder();
            renderer.renderToHtml(input, html);
            adjustHTML(path, html);
            return html;
         };
         if (withOutline && OutlinePageCache.supports(renderer)) {
            final OutlinePageCache.Page page;
            try {
               page = outlinePages.render(renderer, source, forceCacheUpdate, renderHtml);
            } catch (final OutlinePageCache.ClosedException ex) {
               // Disposal invalidates the host request. Only genuine renderer or disk failures belong in the error log.
               return false;
            }
            if (!navigateTo(source, page.path(), true))
               return false;
            outlinePage = page;
            return true;
         }
         final var renderedContentPath = asNonNull(forceCacheUpdate //
               ? renderCache.replace(source, renderHtml, "html")
               : renderCache.computeIfAbsent(source, renderHtml, "html"));
         return navigateTo(source, renderedContentPath, true);
      }

      // Passthrough HTML/XML is source content rather than renderer-generated UI, so it must not receive the native
      // filesystem bridge that generated preview pages use for their validated SVG download controls.
      if (source.isSynced()) {
         if (passthroughHtmlRenderer.supports(source) || passthroughXmlRenderer.supports(source)) {
            return navigateTo(source, path, false);
         }
      } else {
         if (passthroughHtmlRenderer.supports(source)) {
            return navigateTo(source, asNonNull(renderCache.computeIfAbsent(source, sourceArg -> {
               final var htmlBuilder = new StringBuilder();
               htmlBuilder.append(source.contentAsString());
               adjustHTML(path, htmlBuilder);
               return htmlBuilder;
            }, "html")), false);
         }

         if (passthroughXmlRenderer.supports(source)) {
            return navigateTo(source, asNonNull(renderCache.computeIfAbsent(source, sourceArg -> source.contentAsString(), "xml")), false);
         }
      }
      return false;
   }

   private void adjustHTML(final Path path, final StringBuilder html) {
      // add meta footer
      html.append("<!-- " + path.toUri() + " @ " + MiscUtils.getCurrentTime() + " -->");

      final var headEndPos = html.indexOf("</head>");

      if (!HTML_TITLE_TAG_PATTERN.matcher(html).find()) {
         final var sourceFileName = path.getFileName().toString();
         final var extensionStart = sourceFileName.lastIndexOf('.');
         // A leading dot belongs to a dotfile name; treating it as an extension would leave an empty print title.
         final var documentTitle = extensionStart > 0 ? sourceFileName.substring(0, extensionStart) : sourceFileName;
         // Chromium derives its Save as PDF filename from the title. Preserve renderer titles and escape filesystem text.
         html.insert(headEndPos > -1 ? headEndPos : 0, "<title>" + StringUtils.htmlEscape(documentTitle) + "</title>");
      }

      // add <base> tag to be able to resolve relatively referenced images
      html.insert(headEndPos > -1 ? headEndPos : 0, "<base href='" + path.getParent().toUri() + "'>");

      // make # anchor tags work while having <base href> defined
      // see https://stackoverflow.com/questions/8108836/make-anchor-links-refer-to-the-current-page-when-using-base
      html.insert(headEndPos > -1 ? headEndPos : 0, """
         <script>
         document.addEventListener("click", function(event) {
           var elem = event.target;
           if (elem.tagName.toLowerCase() == "a" && elem.getAttribute("href").indexOf("#") === 0) {
             elem.href = location.href + elem.getAttribute("href");
           }
         });
         </script>
         """);
   }

   public boolean supports(final ContentSource source) {
      return passthroughHtmlRenderer.supports(source) || passthroughXmlRenderer.supports(source) || renderers.stream() //
         .anyMatch(renderer -> renderer.supports(source));
   }
}
