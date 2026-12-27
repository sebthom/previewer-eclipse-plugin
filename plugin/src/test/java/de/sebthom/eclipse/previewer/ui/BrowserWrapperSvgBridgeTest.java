/*
 * SPDX-FileCopyrightText: © Sebastian Thomschke and contributors.
 * SPDX-License-Identifier: EPL-2.0
 * SPDX-ArtifactOfProjectHomePage: https://github.com/sebthom/previewer-eclipse-plugin
 */
package de.sebthom.eclipse.previewer.ui;

import static net.sf.jstuff.core.validation.NullAnalysisHelper.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.swt.browser.Browser;
import org.eclipse.swt.browser.LocationAdapter;
import org.eclipse.swt.browser.LocationEvent;
import org.eclipse.swt.browser.LocationListener;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Shell;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.sun.net.httpserver.HttpServer;

import de.sebthom.eclipse.previewer.Constants;
import de.sebthom.eclipse.previewer.util.MiscUtils;
import net.sf.jstuff.core.collection.tuple.Tuple2;

/**
 * Checks that SVG saving and outline navigation stay bound to the generated preview document.
 * Enable explicitly with previewer.tests.browser because ordinary builds may have no graphical session or browser runtime.
 *
 * @author Sebastian Thomschke
 */
@EnabledIfSystemProperty(named = "previewer.tests.browser", matches = "default|ie|edge")
class BrowserWrapperSvgBridgeTest {

   private static final String HAS_BRIDGE = "return typeof window." + Constants.JAVASCRIPT_SAVE_SVG_FUNCTION + " === 'function';";

   @TempDir
   Path directory = lateNonNull();

   private final List<String> navigations = new CopyOnWriteArrayList<>();
   private @Nullable Display display;
   private @Nullable BrowserWrapper wrapper;
   private Browser browser = lateNonNull();

   @BeforeEach
   void createBrowser() throws Exception {
      final var display = this.display = new Display();
      final var browser = this.browser = BrowserTestSupport.createBrowser(new Shell(display));
      browser.addLocationListener(new LocationAdapter() {
         @Override
         public void changing(final LocationEvent event) {
            final var loc = event.location;
            if (loc != null) {
               navigations.add(loc);
            }
         }
      });
      final var wrapper = this.wrapper = new BrowserWrapper(browser);

      // A local destination: Java's HttpServer itself rejects a request line that java.net.URI cannot parse.
      Files.writeString(directory.resolve("destination.html"), "<html><body><p id='destination'>Destination</p></body></html>");
      final var preview = directory.resolve("preview.html");
      Files.writeString(preview, "<html><body><a id='fragment' href='#section'>Fragment</a>"
            + "<a id='local' href='other.html'>Local</a><p id='section'>Section</p></body></html>");
      final var loaded = wrapper.navigateTo(preview, true).toCompletableFuture();
      await(loaded::isDone);
      await(() -> Boolean.TRUE.equals(evaluate(HAS_BRIDGE)));
   }

   @AfterEach
   void disposeBrowser() {
      try {
         if (wrapper != null) {
            wrapper.dispose();
         }
      } finally {
         if (display != null) {
            display.dispose();
         }
      }
   }

   @ParameterizedTest
   // The literal '|' is kept by browsers in a query but rejected by java.net.URI.
   @ValueSource(strings = {"destination.html", "destination.html?a|b"})
   void revokesTheBridgeWhenThePreviewNavigatesAway(final String target) throws Exception {
      navigations.clear();
      assertTrue(browser.execute("location.href = '" + target + "';"));
      await(() -> Boolean.TRUE.equals(evaluate("return document.getElementById('destination') !== null;")));

      if (target.contains("|")) {
         final var reported = navigations.stream().filter(location -> location.contains("/destination.html")).findFirst().orElse("");
         // A backend that escapes the character reports a parsable URI and cannot reach the unparsable-location path.
         assumeTrue(MiscUtils.toURI(reported) == null, () -> "The browser reported a parsable location: " + reported);
      }
      assertEquals(Boolean.FALSE, evaluate(HAS_BRIDGE));

      // Check the lookup itself. The destination must not receive a local heading ID even when no element matches.
      assertTrue(browser.execute("""
         window.receivedHeading = false;
         var lookup = document.getElementById;
         document.getElementById = function(id) {
           if (id === 'private-heading') window.receivedHeading = true;
           return lookup.call(document, id);
         };
         """));
      asNonNull(wrapper).scrollToElement("private-heading");
      assertEquals(Boolean.FALSE, evaluate("return window.receivedHeading;"));

      if (!target.contains("|")) {
         assertTrue(browser.back());
         await(() -> Boolean.TRUE.equals(evaluate("return document.getElementById('section') !== null;")));
         assertSectionRevealed();
      }
   }

   @Test
   void revealsOnlyTheLatestSelectionAfterScrollRestoration() throws Exception {
      final var preview = Files.createDirectory(directory.resolve("Jörg Müller")).resolve("reload.html");
      Files.writeString(preview, outlinePage(""));
      final var current = asNonNull(wrapper);
      // Expand short names first so resolving them in the wrapper cannot hide the lowercase drive.
      final String path = preview.toRealPath().toString();
      final var target = path.charAt(1) == ':' ? Path.of(Character.toLowerCase(path.charAt(0)) + path.substring(1)) : preview;
      final var loaded = current.navigateTo(target, true).thenRun(() -> browser.execute("window.events = 'restored';"));
      current.scrollToElement("intro");
      current.scrollToElement("user-content-intro");
      await(() -> loaded.toCompletableFuture().isDone());
      assertFalse(loaded.toCompletableFuture().isCompletedExceptionally());
      await(() -> "restored:user-content-intro".equals(evaluate("return window.events;")));
      assertEquals(Boolean.TRUE, evaluate(HAS_BRIDGE));
   }

   @Test
   void dropsSelectionsWhenAnotherLoadSupersedesThePreview() throws Exception {
      final var first = directory.resolve("first.html");
      final var second = directory.resolve("second.html");
      Files.writeString(first, outlinePage(""));
      Files.writeString(second, outlinePage(""));
      final var current = asNonNull(wrapper);
      final var superseded = current.navigateTo(first, true).toCompletableFuture();
      current.scrollToElement("intro");
      final var loaded = current.navigateTo(second, true).toCompletableFuture();
      await(loaded::isDone);
      assertTrue(superseded.isCancelled());
      assertFalse(loaded.isCompletedExceptionally());
      current.scrollToElement("user-content-intro");
      await(() -> ":user-content-intro".equals(evaluate("return window.events;")));

      current.dispose();
      wrapper = null;
      final var scrollPos = current.getScrollPos();
      assertEquals(0, scrollPos.get1());
      assertEquals(0, scrollPos.get2());
      assertAll( //
         () -> assertDoesNotThrow(() -> current.setScrollPos(Tuple2.create(10, 20))), //
         () -> assertDoesNotThrow(() -> current.setZoom(1.5f)));
      assertTrue(current.navigateTo(first, true).toCompletableFuture().isCancelled());
   }

   @Test
   void cancelsThePendingLoadWhenThePreviewRedirectsBeforeCompletion() throws Exception {
      final var preview = directory.resolve("redirect.html");
      Files.writeString(preview, "<html><head><script>location.replace('destination.html');</script></head></html>");
      final var current = asNonNull(wrapper);
      final var loaded = current.navigateTo(preview, true).toCompletableFuture();
      current.scrollToElement("private-heading");
      await(() -> Boolean.TRUE.equals(evaluate("return document.getElementById('destination') !== null;")));
      assertTrue(loaded.isCancelled(), () -> "Unexpected preview completion: " + loaded + " for " + navigations);
      assertEquals(Boolean.FALSE, evaluate(HAS_BRIDGE));
   }

   @Test
   void completesAndRevealsWhenTheFragmentChangesDuringLoading() throws Exception {
      final var preview = directory.resolve("hash.html");
      Files.writeString(preview, outlinePage("").replace("</body>", "<script>location.hash = 'one#two';</script></body>"));
      final var current = asNonNull(wrapper);
      final var loaded = current.navigateTo(preview, true).toCompletableFuture();
      current.scrollToElement("intro");
      await(() -> loaded.isDone() && current.getUrl().endsWith("two"));
      assertFalse(loaded.isCompletedExceptionally(), current.getUrl());
      await(() -> ":intro".equals(evaluate("return window.events;")));
      if (MiscUtils.toURI(current.getUrl()) == null) {
         assertEquals(Boolean.FALSE, evaluate(HAS_BRIDGE), "An invalid full URL must not authorize SVG saving");
      }
   }

   @ParameterizedTest
   @ValueSource(strings = {"destination.html", "mailto:preview@example.invalid", "preview.html"})
   void handlesSelectionsDuringPreviewNavigation(final String target) throws Exception {
      final boolean back = "preview.html".equals(target);
      final boolean externalProtocol = target.startsWith("mailto:");
      if (externalProtocol) {
         assumeTrue("edge".equals(browser.getBrowserType()), "WebView2 reports an external launch as a top-level navigation");
         // Let the wrapper see the real navigation event first, then prevent the OS from opening a mail client.
         browser.addLocationListener(LocationListener.changingAdapter(event -> {
            if (event.location.startsWith("mailto:")) {
               event.doit = false;
            }
         }));
      }
      // Hold DOMContentLoaded until the link has been followed. An image would not delay completion on Edge.
      final var requested = new CountDownLatch(1);
      final var release = new CountDownLatch(1);
      final var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
      server.createContext("/hold.js", exchange -> {
         try (exchange) {
            requested.countDown();
            release.await(30, TimeUnit.SECONDS);
            exchange.sendResponseHeaders(204, -1);
         } catch (final InterruptedException ex) {
            Thread.currentThread().interrupt();
         }
      });
      server.start();
      try {
         final var preview = directory.resolve("early.html");
         final var script = "<script defer src='http://127.0.0.1:" + server.getAddress().getPort() + "/hold.js'></script>";
         final var head = "<!doctype html><html><head><meta http-equiv='X-UA-Compatible' content='IE=edge'>" + script + "</head>";
         final var link = "<a id='leave' href='" + target + "'>Leave</a>";
         Files.writeString(preview, outlinePage("").replace("<html>", head).replace("</body>", link + "</body>"));
         final var current = asNonNull(wrapper);
         if (back) {
            current.setRetiredPageCheck((active, location) -> location.toString().endsWith("/preview.html"));
         }
         final var loaded = current.navigateTo(preview, true).toCompletableFuture();
         await(() -> requested.getCount() == 0 && Boolean.TRUE.equals(evaluate("return document.getElementById('leave') !== null;")));
         // IE can replace an unfinished history entry when following a link. Keep the preview reachable via Back.
         if (!externalProtocol && !back) {
            assertTrue(browser.execute("history.pushState(null, '', location.href);"));
         }
         assertFalse(loaded.isDone());
         current.scrollToElement("intro");
         navigations.clear();
         if (back) {
            assertTrue(browser.back());
            await(() -> navigations.stream().anyMatch(location -> location.endsWith("/preview.html")));
         } else {
            click("leave");
            if (externalProtocol) {
               await(() -> navigations.contains(target));
            }
         }
         if (externalProtocol || back) {
            assertFalse(loaded.isCancelled());
            release.countDown();
            await(() -> ":intro".equals(evaluate("return window.events;")));
            assertTrue(current.getUrl().endsWith("/early.html"));
            assertEquals(Boolean.TRUE, evaluate(HAS_BRIDGE));
            assertTrue(loaded.isDone());
            assertFalse(loaded.isCompletedExceptionally());
            return;
         }
         await(() -> Boolean.TRUE.equals(evaluate("return document.getElementById('destination') !== null;")));
         assertTrue(loaded.isCancelled());
         release.countDown();

         assertTrue(browser.back());
         await(() -> current.getUrl().endsWith("/early.html") //
               && Boolean.TRUE.equals(evaluate("return document.readyState === 'complete';")));
         assertEquals(Boolean.FALSE, evaluate(HAS_BRIDGE));
         assertEquals("", evaluate("return window.events;"));
         current.scrollToElement("user-content-intro");
         await(() -> ":user-content-intro".equals(evaluate("return window.events;")));
         assertTrue(loaded.isCancelled());
      } finally {
         release.countDown();
         server.stop(0);
      }
   }

   @Test
   void prefersTheGeneratedHeadingOverAnEarlierRawHeadingWithTheSameId() throws Exception {
      final var preview = directory.resolve("headings.html");
      Files.writeString(preview, """
         <!doctype html><html><head><meta http-equiv="X-UA-Compatible" content="IE=edge"></head><body>
         <h1 id="intro">Raw</h1>
         <details><summary>Contents</summary>
         <h1 id="intro" data-previewer-heading="true">Intro</h1>
         </details>
         <script>
         var headings = document.getElementsByTagName('h1');
         headings[0].scrollIntoView = function() { window.revealed = 'raw'; };
         headings[1].scrollIntoView = function() { window.revealed = this.parentNode.open ? 'generated' : 'hidden'; };
         </script></body></html>
         """);
      final var current = asNonNull(wrapper);
      final var loaded = current.navigateTo(preview, true).toCompletableFuture();
      await(loaded::isDone);
      current.scrollToElement("intro");
      await(() -> evaluate("return window.revealed;") != null);
      assertEquals("generated", evaluate("return window.revealed;"));
   }

   @Test
   void revealsThePrefixedAnchorEvenWhenTheUnprefixedIdExists() throws Exception {
      final var preview = directory.resolve("github.html");
      Files.writeString(preview, outlinePage("data-previewer-anchor-prefix='user-content-'"));
      final var current = asNonNull(wrapper);
      final var loaded = current.navigateTo(preview, true).toCompletableFuture();
      await(loaded::isDone);
      current.scrollToElement("user-content-intro");
      await(() -> ":user-content-user-content-intro".equals(evaluate("return window.events;")));
   }

   private static String outlinePage(final String attributes) {
      return """
         <html><body %s>
         <h1 id="intro">Intro</h1>
         <h1 id="user-content-intro">User Content Intro</h1>
         <h1 id="user-content-user-content-intro">Other</h1>
         <script>
         window.events = '';
         var headings = document.getElementsByTagName('h1');
         for (var i = 0; i < headings.length; i++) {
           headings[i].scrollIntoView = function() { window.events += ':' + this.id; };
         }
         </script></body></html>
         """.formatted(attributes);
   }

   @Test
   void keepsTheBridgeForFragmentsAndCancelledNavigation() throws Exception {
      final var wrapper = asNonNull(this.wrapper);
      final var url = wrapper.getUrl();
      wrapper.setShouldOverrideNavigation(target -> target.toString().endsWith("/other.html"));
      final var retired = directory.toRealPath().resolve("retired.html").toUri();
      wrapper.setRetiredPageCheck((current, target) -> wrapper.isSameDocument(retired, target));

      click("local");
      await(() -> navigations.stream().anyMatch(location -> location.endsWith("/other.html")));
      assertEquals(url, wrapper.getUrl());
      assertEquals(Boolean.TRUE, evaluate(HAS_BRIDGE));

      // A history entry can have a fragment that cannot be parsed as part of a java.net.URI.
      assertTrue(browser.execute("location.href = 'retired.html#section#second';"));
      await(() -> navigations.stream().anyMatch(location -> location.contains("/retired.html")));
      assertEquals(url, wrapper.getUrl());
      assertEquals(Boolean.TRUE, evaluate(HAS_BRIDGE));

      click("fragment");
      await(() -> wrapper.getUrl().endsWith("#section"));
      assertEquals(Boolean.TRUE, evaluate(HAS_BRIDGE));
      assertSectionRevealed();

      // The generated page can append a second in-page link to the existing fragment.
      assertTrue(browser.execute("location.href = location.href + '#second';"));
      await(() -> wrapper.getUrl().endsWith("second"));
      assertSectionRevealed();
   }

   private void assertSectionRevealed() throws InterruptedException {
      assertTrue(browser.execute("window.revealed = false; document.getElementById('section').scrollIntoView = function() {"
            + " window.revealed = true; };"));
      asNonNull(wrapper).scrollToElement("section");
      await(() -> Boolean.TRUE.equals(evaluate("return window.revealed;")));
   }

   private void click(final String id) {
      assertTrue(browser.execute("document.getElementById('" + id + "').click();"));
   }

   private @Nullable Object evaluate(final String script) {
      try {
         return browser.evaluate(script);
      } catch (final RuntimeException ex) {
         // Readiness probes can run before the native document is available.
         return null;
      }
   }

   private void await(final BooleanSupplier condition) throws InterruptedException {
      BrowserTestSupport.await(asNonNull(display), condition);
   }
}
