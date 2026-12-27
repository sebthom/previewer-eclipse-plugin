/*
 * SPDX-FileCopyrightText: © Sebastian Thomschke and contributors.
 * SPDX-FileContributor: Sebastian Thomschke
 * SPDX-License-Identifier: EPL-2.0
 * SPDX-ArtifactOfProjectHomePage: https://github.com/sebthom/previewer-eclipse-plugin
 */
package de.sebthom.eclipse.previewer.renderer.html;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.FutureTask;
import java.util.concurrent.atomic.AtomicReference;

import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swt.widgets.Synchronizer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;

import de.sebthom.eclipse.previewer.ui.BrowserTestSupport;

/**
 * Exercises a toolbar zoom while a background refresh waits for the native preview browser.
 *
 * @author Sebastian Thomschke
 */
@EnabledIfSystemProperty(named = "previewer.tests.browser", matches = "default|ie|edge")
class HtmlPageNavigationTest {

   @Test
   void zoomDuringRefreshReachesTheNewDocument(@TempDir final Path directory) throws Exception {
      final var source = directory.resolve("source.md");
      final var first = Files.writeString(directory.resolve("first.html"), "<html><body>First</body></html>");
      final var second = Files.writeString(directory.resolve("second.html"), "<html><body id='second'>Second</body></html>");
      final var display = new Display();
      try {
         final var browser = BrowserTestSupport.createBrowser(new Shell(display));
         final var wrapper = BrowserTestSupport.wrap(browser);
         try {
            final var loaded = new AtomicReference<@Nullable Path>();
            final var navigation = new HtmlPageNavigation(wrapper, loaded::set);
            assertTrue(navigation.navigateTo(source, first, true));
            BrowserTestSupport.await(display, () -> first.equals(loaded.get()));
            navigation.setZoom(1.25f);

            final var refresh = new FutureTask<>(() -> navigation.navigateTo(source, second, true));
            final var worker = new Thread(refresh, "HTML preview refresh");
            worker.setDaemon(true);
            final var synchronizer = new Synchronizer(display) {
               boolean intercepted;
               boolean heldMonitor;

               @Override
               protected void syncExec(final @Nullable Runnable runnable) {
                  final var caller = Thread.currentThread();
                  if (caller != worker || runnable == null || intercepted) {
                     super.syncExec(runnable);
                     return;
                  }
                  // Sample the lock on the worker. Calling zoom while it holds that lock would hang the test itself.
                  intercepted = true;
                  heldMonitor = Thread.holdsLock(navigation);
                  super.syncExec(() -> {
                     if (!heldMonitor) {
                        navigation.setZoom(1.5f);
                     }
                     runnable.run();
                  });
               }
            };
            display.setSynchronizer(synchronizer);
            worker.start();
            BrowserTestSupport.await(display, refresh::isDone);
            assertTrue(refresh.get());
            assertTrue(synchronizer.intercepted, "Refresh must request SWT execution");
            assertFalse(synchronizer.heldMonitor, "Refresh held the navigation monitor while waiting for SWT");
            BrowserTestSupport.await(display, () -> second.equals(loaded.get()));
            assertTrue(navigation.isInternalNavigation(second.toRealPath()));
            assertEquals(1.5f, navigation.getZoom());
            // The old page was zoomed too. Check both the revision and the applied scale in the same document.
            BrowserTestSupport.await(display, () -> Boolean.TRUE.equals(browser.evaluate(
               "return document.body.id === 'second' && document.body.style.transform === 'scale(1.5)';")));
         } finally {
            wrapper.dispose();
         }
      } finally {
         display.dispose();
      }
   }
}
