/*
 * SPDX-FileCopyrightText: © Sebastian Thomschke and contributors.
 * SPDX-License-Identifier: EPL-2.0
 * SPDX-ArtifactOfProjectHomePage: https://github.com/sebthom/previewer-eclipse-plugin
 */
package de.sebthom.eclipse.previewer.renderer.html;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;
import java.io.UncheckedIOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiPredicate;

import org.eclipse.core.runtime.content.IContentType;
import org.eclipse.jdt.annotation.NonNull;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import de.sebthom.eclipse.previewer.api.ContentSource;
import de.sebthom.eclipse.previewer.api.HtmlPreviewRenderer;
import de.sebthom.eclipse.previewer.api.OutlineEntry;
import de.sebthom.eclipse.previewer.util.ContentSources.ContentSourceSnapshot;
import de.sebthom.eclipse.previewer.util.MiscUtils;

/**
 * Checks that an editor's HTML and outline use the same revision even while the file changes or another editor renders it.
 *
 * @author Sebastian Thomschke
 */
class OutlinePageCacheTest {

   private static class Renderer implements HtmlPreviewRenderer {
      @Override
      public void renderToHtml(final ContentSource source, final Appendable out) throws IOException {
         out.append(source.contentAsString());
      }

      @Override
      public void dispose() {
      }
   }

   // The file changes during rendering. Keep its stamp fixed to exercise saves indistinguishable by timestamp.
   private record FileSource(@NonNull Path path) implements ContentSource {
      @Override
      public String contentAsString() throws IOException {
         return Files.readString(path);
      }

      @Override
      public InputStream contentAsInputStream() throws IOException {
         return Files.newInputStream(path);
      }

      @Override
      public Reader contentAsReader() throws IOException {
         return Files.newBufferedReader(path);
      }

      @Override
      public List<IContentType> contentTypes() {
         return List.of();
      }

      @Override
      public boolean isSnapshot() {
         return false;
      }

      @Override
      public boolean isSynced() {
         return true;
      }

      @Override
      public long lastModified() {
         return 1;
      }
   }

   private final Renderer renderer = new Renderer() {
      @Override
      public @Nullable List<OutlineEntry> computeOutline(final ContentSource source) throws IOException {
         final var text = source.contentAsString();
         return List.of(new OutlineEntry(text, text));
      }
   };

   @Test
   void onlyTextContributionsThatOverrideComputeOutlineNeedSnapshots() {
      assertFalse(OutlinePageCache.supports(new Renderer()));
      assertTrue(OutlinePageCache.supports(renderer));
   }

   @Test
   void outlineReadErrorsLeaveTheGeneratedHtmlAvailable(@TempDir final Path directory) throws IOException {
      final var failing = new Renderer() {
         @Override
         public @Nullable List<OutlineEntry> computeOutline(final ContentSource source) throws IOException {
            throw new IOException("Cannot read headings");
         }
      };
      final var source = new ContentSourceSnapshot(Path.of("test.md"), "same", 1, List.of());
      try (var cache = new OutlinePageCache(directory)) {
         final var page = cache.render(failing, source, false, ContentSource::contentAsString);
         assertThrows(UncheckedIOException.class, page::computeOutline);
         assertEquals("same", Files.readString(page.path()));
      }
   }

   @Test
   void capturesOnceAndKeepsEachEditorsPageIndependent(@TempDir final Path directory) throws IOException {
      final var file = Files.writeString(directory.resolve("source.md"), "before");
      final var source = new FileSource(file);
      final var pages = directory.resolve("Jörg Müller");
      try (var first = new OutlinePageCache(pages);
           var second = new OutlinePageCache(pages)) {
         assertFalse(Files.exists(pages));
         final var old = first.render(renderer, source, false, snapshot -> {
            Files.writeString(file, "after");
            return snapshot.contentAsString();
         });
         assertEquals("before", old.source().contentAsString());
         assertSame(renderer, old.renderer());
         assertEquals(List.of(new OutlineEntry("before", "before")), old.computeOutline());
         final var other = second.render(renderer, source, false, ContentSource::contentAsString);
         assertEquals("after", Files.readString(other.path()));
         assertEquals("before", Files.readString(old.path()));
         first.loaded(old.path());
         final var updated = first.render(renderer, source, false, ContentSource::contentAsString);
         assertEquals("after", Files.readString(updated.path()));
         assertNotEquals(other.path(), updated.path());
         assertTrue(Files.exists(old.path()));
         final BiPredicate<URI, URI> sameDocument = (left, right) -> MiscUtils.isSameDocument(left, right, StandardCharsets.UTF_8);
         final var before = old.path().toUri();
         final var after = updated.path().toUri();
         // Rendering alone does not change the accepted page. Once accepted, the previous page is stale even before deletion.
         assertFalse(first.isRetiredPage(before, before, sameDocument));
         assertTrue(first.isRetiredPage(after, before, sameDocument));
         first.loaded(updated.path());
         assertFalse(Files.exists(old.path()));
         assertTrue(Files.exists(other.path()));
         // Back can revisit an anchor on a page that has already been removed.
         assertTrue(first.isRetiredPage(after, URI.create(before + "#intro"), sameDocument));
         final var ieTarget = URI.create(before.toString().replace("ö", "%F6").replace("ü", "%FC"));
         final BiPredicate<URI, URI> ie = (left, right) -> MiscUtils.isSameDocument(left, right, StandardCharsets.ISO_8859_1);
         assertTrue(first.isRetiredPage(after, ieTarget, ie));
         assertFalse(first.isRetiredPage(after, URI.create(after + "#intro"), sameDocument));
         assertFalse(first.isRetiredPage(after, URI.create(before + "?other"), sameDocument));
         assertFalse(first.isRetiredPage(after, other.path().toUri(), sameDocument));
         assertFalse(first.isRetiredPage(after, directory.resolve(pages.relativize(old.path())).toUri(), sameDocument));
         assertFalse(first.isRetiredPage(after, directory.resolve("missing/preview-123.html").toUri(), sameDocument));
         assertFalse(first.isRetiredPage(after, pages.resolve("missing.html").toUri(), sameDocument));
      }
      assertEquals("after", Files.readString(file));
      try (var files = Files.list(pages)) {
         assertEquals(0, files.count());
      }
   }

   @Test
   void reusesOnlyMatchingPagesAndIgnoresSupersededLoads(@TempDir final Path directory) throws IOException {
      final var source = new ContentSourceSnapshot(Path.of("test.md"), "same", 1, List.of());
      try (var cache = new OutlinePageCache(directory)) {
         final var initial = cache.render(renderer, source, false, ContentSource::contentAsString);
         cache.loaded(initial.path());
         final var hit = cache.render(renderer, source, false, ignored -> fail("Unexpected render on cache hit"));
         assertEquals(initial.path(), hit.path());
         assertEquals(List.of(new OutlineEntry("same", "same")), hit.computeOutline());

         final var forced = cache.render(renderer, source, true, ignored -> "forced");
         assertNotEquals(initial.path(), forced.path());
         assertEquals("same", Files.readString(initial.path()));
         final var replacement = cache.render(new Renderer(), source, false, ignored -> "different renderer");
         assertEquals("different renderer", Files.readString(replacement.path()));
         cache.loaded(forced.path());
         assertTrue(Files.exists(initial.path()));
         assertTrue(Files.exists(replacement.path()));
         cache.loaded(replacement.path());
         assertFalse(Files.exists(initial.path()));
         assertFalse(Files.exists(forced.path()));

         final var another = new ContentSourceSnapshot(Path.of("another.md"), "same", 1, List.of());
         final var moved = cache.render(replacement.renderer(), another, false, ignored -> "different path");
         assertEquals("different path", Files.readString(moved.path()));
         assertThrows(IOException.class, () -> cache.render(replacement.renderer(), another, true, ignored -> {
            throw new IOException("Failed to render");
         }));
         assertEquals(moved.path(), cache.render(replacement.renderer(), another, false, ignored -> fail("Lost cache entry")).path());

         // Superseded loads may never complete. Only the displayed page and the two newest loads can still be needed.
         final var pending = cache.render(renderer, another, true, ContentSource::contentAsString);
         final var latest = cache.render(renderer, another, true, ContentSource::contentAsString);
         assertFalse(Files.exists(moved.path()));
         assertTrue(Files.exists(replacement.path()));
         assertTrue(Files.exists(pending.path()));
         assertTrue(Files.exists(latest.path()));
         try (var files = Files.list(directory)) {
            assertEquals(3, files.count());
         }
      }
   }

   @Test
   void rejectsFailedNavigationBeforePublishingTheOutline() {
      final var rejected = new IllegalStateException("Browser rejected URL");
      final var restored = new AtomicBoolean();
      final var failure = assertThrows(IOException.class, () -> ExtensibleHtmlPreviewRenderer.onPageLoad(CompletableFuture.failedStage(
         rejected), () -> restored.set(true)));
      assertSame(rejected, failure.getCause());
      assertFalse(restored.get());
   }

   @Test
   void cancelledLoadsAreQuietAndPendingLoadsRestoreOnlyOnSuccess() throws IOException {
      final var restored = new AtomicBoolean();
      final var cancelled = new CompletableFuture<@Nullable Void>();
      cancelled.cancel(false);
      assertFalse(ExtensibleHtmlPreviewRenderer.onPageLoad(cancelled, () -> restored.set(true)));
      assertFalse(restored.get());

      final var pending = new CompletableFuture<@Nullable Void>();
      assertTrue(ExtensibleHtmlPreviewRenderer.onPageLoad(pending, () -> restored.set(true)));
      assertFalse(restored.get());
      pending.complete(null);
      assertTrue(restored.get());
   }

   @Test
   void closeDoesNotWaitForRenderingOrLeakALatePage(@TempDir final Path directory) throws IOException {
      final var source = new ContentSourceSnapshot(Path.of("test.md"), "same", 1, List.of());
      try (var cache = new OutlinePageCache(directory)) {
         assertThrows(OutlinePageCache.ClosedException.class, () -> cache.render(renderer, source, false, ignored -> {
            CompletableFuture.runAsync(cache::close).orTimeout(5, TimeUnit.SECONDS).join();
            return "late";
         }));
      }
      try (var files = Files.list(directory)) {
         assertEquals(0, files.count());
      }
   }
}
