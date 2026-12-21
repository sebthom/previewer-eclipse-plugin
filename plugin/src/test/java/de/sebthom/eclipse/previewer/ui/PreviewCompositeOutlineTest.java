/*
 * SPDX-FileCopyrightText: © Sebastian Thomschke and contributors.
 * SPDX-License-Identifier: EPL-2.0
 * SPDX-ArtifactOfProjectHomePage: https://github.com/sebthom/previewer-eclipse-plugin
 */
package de.sebthom.eclipse.previewer.ui;

import static net.sf.jstuff.core.validation.NullAnalysisHelper.*;
import static org.junit.jupiter.api.Assertions.*;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.io.Reader;
import java.io.StringReader;
import java.lang.reflect.Proxy;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.eclipse.core.runtime.IConfigurationElement;
import org.eclipse.core.runtime.content.IContentType;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.swt.SWT;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Shell;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import de.sebthom.eclipse.previewer.api.ContentSource;
import de.sebthom.eclipse.previewer.api.OutlineEntry;
import de.sebthom.eclipse.previewer.api.PreviewRenderer;

/**
 * Verifies that the host publishes the renderer's outline after a successful render, clears it when a message replaces the
 * preview, and forwards reveal requests to the visible renderer.
 * Enable explicitly with previewer.tests.browser because ordinary builds may have no graphical session.
 *
 * @author Sebastian Thomschke
 */
@EnabledIfSystemProperty(named = "previewer.tests.browser", matches = "default|ie|edge")
class PreviewCompositeOutlineTest {

   static final class OutlineRenderer implements PreviewRenderer {
      volatile @Nullable List<OutlineEntry> outline = List.of(new OutlineEntry("Title", "title"));
      final List<String> revealed = new ArrayList<>();

      @Override
      public void init(final Composite parent) {
      }

      @Override
      public boolean render(final ContentSource source, final boolean forceCacheUpdate) {
         return true;
      }

      @Override
      public @Nullable List<OutlineEntry> getOutline() {
         return outline;
      }

      @Override
      public void revealOutlineEntry(final String targetId) {
         revealed.add(targetId);
      }

      @Override
      public float getZoom() {
         return 1;
      }

      @Override
      public void setZoom(final float level) {
      }

      @Override
      public void dispose() {
      }
   }

   private record TestSource(String name) implements ContentSource {
      @Override
      public InputStream contentAsInputStream() {
         return new ByteArrayInputStream(new byte[0]);
      }

      @Override
      public Reader contentAsReader() {
         return new StringReader("");
      }

      @Override
      public String contentAsString() {
         return "";
      }

      @Override
      public List<IContentType> contentTypes() {
         return List.of();
      }

      @Override
      public boolean isSnapshot() {
         return true;
      }

      @Override
      public boolean isSynced() {
         return false;
      }

      @Override
      public long lastModified() {
         return 0;
      }

      @Override
      public Path path() {
         return Path.of("/tmp/" + name);
      }
   }

   private static IConfigurationElement configuration(final PreviewRenderer renderer) {
      return (IConfigurationElement) Proxy.newProxyInstance(IConfigurationElement.class.getClassLoader(), new Class<?>[] {
         IConfigurationElement.class}, (proxy, method, args) -> switch (method.getName()) {
            case "createExecutableExtension" -> renderer;
            case "getName" -> "previewRenderer";
            case "getAttribute" -> "file-extensions".equals(asNonNull(args)[0]) ? "txt" : null;
            case "getChildren" -> new IConfigurationElement[0];
            default -> throw new AssertionError("Unexpected configuration call: " + method);
         });
   }

   private @Nullable Display display;
   private Shell shell = lateNonNull();
   private final OutlineRenderer renderer = new OutlineRenderer();
   private final List<@Nullable List<OutlineEntry>> published = new ArrayList<>();

   @BeforeEach
   void createShell() {
      final var newDisplay = new Display();
      display = newDisplay;
      shell = new Shell(newDisplay);
   }

   @AfterEach
   void disposeDisplay() {
      final var currentDisplay = display;
      if (currentDisplay == null)
         return;
      try {
         if (!shell.isDisposed()) {
            shell.dispose();
         }
      } finally {
         currentDisplay.dispose();
      }
   }

   private PreviewComposite createHost() {
      final var host = new PreviewComposite(shell, SWT.NONE, false, new IConfigurationElement[] {configuration(renderer)});
      host.setOutlineListener(published::add);
      return host;
   }

   @Test
   void publishesTheOutlineAfterRenderClearsItOnMessagesAndRevealsInTheActiveRenderer() throws Exception {
      final var host = createHost();

      host.render(new TestSource("a.txt"), false);
      BrowserTestSupport.await(asNonNull(display), () -> !published.isEmpty() && published.get(published.size() - 1) != null);
      assertEquals(renderer.outline, published.get(published.size() - 1));
      assertEquals(renderer.outline, host.getOutline());

      host.revealOutlineEntry("title");
      assertEquals(List.of("title"), renderer.revealed);

      host.showMessage("Something went wrong");
      assertNull(published.get(published.size() - 1));
      assertNull(host.getOutline());
   }
}
