/*
 * SPDX-FileCopyrightText: © Sebastian Thomschke and contributors.
 * SPDX-FileContributor: Sebastian Thomschke
 * SPDX-License-Identifier: EPL-2.0
 * SPDX-ArtifactOfProjectHomePage: https://github.com/sebthom/previewer-eclipse-plugin
 */
package de.sebthom.eclipse.previewer.renderer.html;

import static net.sf.jstuff.core.validation.NullAnalysisHelper.*;

import java.io.IOException;
import java.nio.file.Path;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CompletionStage;
import java.util.function.Consumer;

import org.eclipse.jdt.annotation.Nullable;

import de.sebthom.eclipse.commons.ui.UI;
import de.sebthom.eclipse.previewer.ui.BrowserWrapper;
import net.sf.jstuff.core.collection.LRUMap;
import net.sf.jstuff.core.collection.tuple.Tuple2;

/**
 * Tracks navigation, zoom and scroll position for each source displayed in a single preview browser.
 *
 * @author Sebastian Thomschke
 */
final class HtmlPageNavigation {

   private static final class PageState {
      Tuple2<Integer, Integer> scrollPos = Tuple2.create(0, 0);
      float zoomLevel = 1.0f;
   }

   private final BrowserWrapper browser;
   private final Consumer<Path> onLoaded;

   // SWT owns all page state. A worker holding a lock across syncExec could block a zoom action on SWT.
   private final LRUMap<String, PageState> pageStates = new LRUMap<>(500);
   private @Nullable String currentPageStateKey;
   private @Nullable Path currentRenderedContentPath;

   HtmlPageNavigation(final BrowserWrapper browser, final Consumer<Path> onLoaded) {
      this.browser = browser;
      this.onLoaded = onLoaded;
   }

   static Path toCanonicalPath(final Path path) {
      final Path absolutePath = path.toAbsolutePath().normalize();
      try {
         return absolutePath.toRealPath();
      } catch (final IOException ex) {
         return absolutePath;
      }
   }

   boolean isInternalNavigation(final Path target) {
      final var currentRenderedContentPath = this.currentRenderedContentPath;
      if (currentRenderedContentPath == null)
         return false;

      // SWT/WebView can report more than one navigation event for the generated preview page. Keep treating the current
      // rendered output as an internal page load so it is never opened as a linked file editor.
      return currentRenderedContentPath.equals(target);
   }

   private @Nullable PageState currentPageState() {
      final var key = currentPageStateKey;
      return key == null ? null : pageStates.get(key);
   }

   float getZoom() {
      return UI.supply(() -> {
         final var page = currentPageState();
         return page == null ? 1.0f : page.zoomLevel;
      });
   }

   private PageState getOrCreatePageState(final String pageStateKey) {
      return asNonNull(pageStates.computeIfAbsent(pageStateKey, key -> new PageState()));
   }

   void setZoom(final float level) {
      UI.run(() -> {
         final var key = currentPageStateKey;
         if (key != null) {
            getOrCreatePageState(key).zoomLevel = level;
            browser.setZoom(level);
         }
      });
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

   boolean navigateTo(final Path sourcePath, final Path renderedContentPath, final boolean enableSvgSaving) throws IOException {
      final var targetKey = sourcePath.toString();
      final var canonicalPath = toCanonicalPath(renderedContentPath);
      final var startNavigation = browser.prepareNavigation(renderedContentPath, enableSvgSaving);

      return UI.supply(() -> {
         final var previousPage = currentPageState();
         if (previousPage != null) {
            previousPage.scrollPos = browser.getScrollPos();
         }

         final var page = getOrCreatePageState(targetKey);
         // The local link handler can run inside setUrl, before the browser reports whether it accepted the navigation.
         final var previousPath = currentRenderedContentPath;
         currentRenderedContentPath = canonicalPath;
         boolean accepted = false;
         try {
            accepted = onPageLoad(startNavigation.get(), () -> restorePage(renderedContentPath, page));
            return accepted;
         } finally {
            if (accepted) {
               currentPageStateKey = targetKey;
            } else {
               currentRenderedContentPath = previousPath;
            }
         }
      });
   }

   private void restorePage(final Path path, final PageState page) {
      onLoaded.accept(path);
      // Zoom can change during the load. Restore the latest value before scrolling or revealing an outline selection.
      if (page.zoomLevel != 1.0f) {
         browser.setZoom(page.zoomLevel);
      }
      if (page.scrollPos.get1() > 0 || page.scrollPos.get2() > 0) {
         browser.setScrollPos(page.scrollPos);
      }
   }
}
