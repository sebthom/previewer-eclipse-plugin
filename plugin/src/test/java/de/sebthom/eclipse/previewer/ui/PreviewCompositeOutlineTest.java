/*
 * SPDX-FileCopyrightText: © Sebastian Thomschke and contributors.
 * SPDX-License-Identifier: EPL-2.0
 * SPDX-ArtifactOfProjectHomePage: https://github.com/sebthom/previewer-eclipse-plugin
 */
package de.sebthom.eclipse.previewer.ui;

import static net.sf.jstuff.core.validation.NullAnalysisHelper.*;
import static org.junit.jupiter.api.Assertions.*;

import java.lang.reflect.Proxy;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import org.eclipse.core.runtime.IConfigurationElement;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jface.viewers.ITreeSelection;
import org.eclipse.jface.viewers.StructuredSelection;
import org.eclipse.swt.SWT;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swt.widgets.Tree;
import org.eclipse.ui.views.contentoutline.IContentOutlinePage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import de.sebthom.eclipse.previewer.api.ContentSource;
import de.sebthom.eclipse.previewer.api.OutlineEntry;
import de.sebthom.eclipse.previewer.api.PreviewRenderer;
import de.sebthom.eclipse.previewer.util.ContentSources.ContentSourceSnapshot;

/**
 * Verifies that the host publishes the renderer's outline after a successful render, clears it when a message replaces the
 * preview, and forwards reveal requests to the visible renderer.
 * Enable explicitly with previewer.tests.browser because ordinary builds may have no graphical session.
 *
 * @author Sebastian Thomschke
 */
@EnabledIfSystemProperty(named = "previewer.tests.browser", matches = "default|ie|edge")
class PreviewCompositeOutlineTest {

   private static final ContentSource SOURCE = new ContentSourceSnapshot(Path.of("/tmp/a.txt"), "", 0, List.of());

   static final class OutlineRenderer implements PreviewRenderer {
      volatile @Nullable List<OutlineEntry> outline = List.of(new OutlineEntry("Title", "title"));
      final List<String> revealed = new ArrayList<>();
      private float zoom = 2;
      int outlineReads;
      @Nullable
      Error outlineError;

      @Override
      public void init(final Composite parent) {
      }

      @Override
      public boolean render(final ContentSource source, final boolean forceCacheUpdate) {
         return true;
      }

      @Override
      public @Nullable List<OutlineEntry> getOutline() {
         outlineReads++;
         final var error = outlineError;
         if (error != null)
            throw error;
         return outline;
      }

      @Override
      public void revealOutlineEntry(final String targetId) {
         revealed.add(targetId);
      }

      @Override
      public float getZoom() {
         return zoom;
      }

      @Override
      public void setZoom(final float level) {
         zoom = level;
      }

      @Override
      public void dispose() {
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
   void reusesTheEditorsOutlinePageUntilItIsDisposed() {
      final var editor = new PreviewEditor();
      final var first = asNonNull(editor.getAdapter(IContentOutlinePage.class));
      first.createControl(shell);
      try {
         assertSame(first, editor.getAdapter(IContentOutlinePage.class));
      } finally {
         first.dispose();
      }

      final var reopened = asNonNull(editor.getAdapter(IContentOutlinePage.class));
      try {
         assertNotSame(first, reopened);
         reopened.createControl(shell);
         assertFalse(asNonNull(reopened.getControl()).isDisposed());
      } finally {
         reopened.dispose();
      }
   }

   @Test
   void restoresDuplicateSiblingsAndMultipleSelectionsWithoutRevealingAgain() {
      final var page = new PreviewOutlinePage(List.of(), renderer.revealed::add, disposed -> { /* */ });
      page.createControl(shell);
      try {
         final var first = new OutlineEntry("Setup", "setup", List.of(new OutlineEntry("A", "a")));
         final var second = new OutlineEntry("Setup", "setup-1", List.of(new OutlineEntry("B", "b")));
         final var last = new OutlineEntry("Last", "last");
         page.setOutline(List.of(first, second, last));
         final var tree = (Tree) asNonNull(page.getControl());
         tree.getItem(0).setExpanded(false);
         page.setSelection(new StructuredSelection(List.of(first, last)));
         renderer.revealed.clear();

         final var edited = new OutlineEntry("Setup", "setup", List.of(new OutlineEntry("Edited", "edited")));
         page.setOutline(List.of(edited, second, last));
         assertFalse(tree.getItem(0).getExpanded());
         assertTrue(tree.getItem(1).getExpanded());
         assertEquals(List.of(edited, last), ((ITreeSelection) page.getSelection()).toList());
         assertTrue(renderer.revealed.isEmpty());
         page.setOutline(List.of(edited, second));
         assertEquals(List.of(edited), ((ITreeSelection) page.getSelection()).toList());
      } finally {
         page.dispose();
      }
   }

   @Test
   void keepsTreeItemsForEquivalentOutlinesAndShowsChangedLabels() {
      final var entries = new ArrayList<OutlineEntry>();
      entries.add(new OutlineEntry("Title", "title"));
      renderer.outline = entries;
      final var page = new PreviewOutlinePage(PreviewComposite.readOutline(renderer, Assertions::fail), renderer.revealed::add,
         disposed -> { /* */ });
      page.createControl(shell);
      try {
         final var tree = (Tree) asNonNull(page.getControl());
         final var original = tree.getItem(0);
         page.setOutline(List.of(new OutlineEntry("Title", "title")));
         assertSame(original, tree.getItem(0));

         entries.set(0, new OutlineEntry("Renamed", "title"));
         page.setOutline(PreviewComposite.readOutline(renderer, Assertions::fail));
         assertEquals("Renamed", tree.getItem(0).getText());
      } finally {
         page.dispose();
      }
   }

   @Test
   void restoresExpansionUnderACollapsedRoot() {
      final var child = new OutlineEntry("Child", "child", List.of(new OutlineEntry("Leaf", "leaf")));
      final var root = new OutlineEntry("Root", "root", List.of(child));
      final var page = new PreviewOutlinePage(List.of(root), renderer.revealed::add, disposed -> { /* */ });
      page.createControl(shell);
      try {
         final var tree = (Tree) asNonNull(page.getControl());
         tree.getItem(0).setExpanded(false);
         page.setOutline(List.of(root, new OutlineEntry("Other", "other")));
         final var restored = tree.getItem(0);
         assertFalse(restored.getExpanded());
         restored.setExpanded(true);
         assertTrue(restored.getItem(0).getExpanded());
      } finally {
         page.dispose();
      }
   }

   @Test
   void restoresAWideOutlineByTargetAfterReordering() {
      final var entries = new ArrayList<OutlineEntry>();
      for (int index = 0; index < 256; index++) {
         entries.add(new OutlineEntry("Repeated", "item-" + index, List.of(new OutlineEntry("Leaf", "leaf-" + index))));
      }
      final var page = new PreviewOutlinePage(List.copyOf(entries), renderer.revealed::add, disposed -> { /* */ });
      page.createControl(shell);
      try {
         final var tree = (Tree) asNonNull(page.getControl());
         tree.getItem(0).setExpanded(false);
         Collections.reverse(entries);
         page.setOutline(entries);
         assertFalse(tree.getItem(255).getExpanded());
         assertTrue(tree.getItem(0).getExpanded());
      } finally {
         page.dispose();
      }
   }

   @Test
   void reportsOptionalOutlineErrorsWithoutFailingTheRenderer() {
      final var failures = new ArrayList<Throwable>();
      for (final var error : List.of(new NoClassDefFoundError("optional"), new StackOverflowError())) {
         renderer.outlineError = error;
         assertNull(PreviewComposite.readOutline(renderer, failures::add));
         assertSame(error, failures.get(failures.size() - 1));
      }
   }

   @Test
   void skipsOutlineExtractionWithoutAConsumer() throws Exception {
      final var host = new PreviewComposite(shell, SWT.NONE, false, new IConfigurationElement[] {configuration(renderer)});
      host.render(SOURCE, false);
      // The renderer becomes active only after the host has decided whether to read its outline.
      BrowserTestSupport.await(asNonNull(display), () -> host.getZoom() == renderer.getZoom());
      assertEquals(0, renderer.outlineReads);
      host.setOutlineListener(published::add);
      host.render(SOURCE, false);
      BrowserTestSupport.await(asNonNull(display), () -> published.contains(renderer.outline));
      assertEquals(1, renderer.outlineReads);
   }

   @Test
   void publishesTheOutlineAfterRenderClearsItOnMessagesAndRevealsInTheActiveRenderer() throws Exception {
      final var host = createHost();

      host.render(SOURCE, false);
      BrowserTestSupport.await(asNonNull(display), () -> !published.isEmpty() && published.get(published.size() - 1) != null);
      assertEquals(renderer.outline, published.get(published.size() - 1));

      host.setZoom(3);
      assertEquals(3, renderer.getZoom());
      host.revealOutlineEntry("title");
      assertEquals(List.of("title"), renderer.revealed);

      published.clear();
      host.prepareBrowserFallback();
      host.render(SOURCE, true);
      BrowserTestSupport.await(asNonNull(display), () -> published.contains(renderer.outline));
      assertEquals(List.of(asNonNull(renderer.outline)), published, "Preparing the Edge fallback must not clear the active outline");

      host.showMessage("Something went wrong");
      assertNull(published.get(published.size() - 1));
      assertEquals(1, host.getZoom());
      host.setZoom(4);
      host.revealOutlineEntry("hidden");
      assertEquals(3, renderer.getZoom());
      assertEquals(List.of("title"), renderer.revealed);
   }
}
