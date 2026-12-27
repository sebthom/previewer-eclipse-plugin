/*
 * SPDX-FileCopyrightText: © Sebastian Thomschke and contributors.
 * SPDX-License-Identifier: EPL-2.0
 * SPDX-ArtifactOfProjectHomePage: https://github.com/sebthom/previewer-eclipse-plugin
 */
package de.sebthom.eclipse.previewer.renderer.html;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.function.BiPredicate;

import org.eclipse.jdt.annotation.NonNull;
import org.eclipse.jdt.annotation.Nullable;

import de.sebthom.eclipse.previewer.Plugin;
import de.sebthom.eclipse.previewer.api.ContentSource;
import de.sebthom.eclipse.previewer.api.HtmlPreviewRenderer;
import de.sebthom.eclipse.previewer.api.OutlineEntry;
import net.sf.jstuff.core.functional.ThrowingFunction;

/**
 * Keeps one editor's outline source and generated page together. Renders are serialized by the host, but browser load
 * notifications and disposal can race with a render. Never hold the state lock while calling a renderer or writing a page.
 *
 * @author Sebastian Thomschke
 */
final class OutlinePageCache implements AutoCloseable {

   /** Signals disposal to the HTML renderer without suppressing real I/O errors from a contribution. */
   static final class ClosedException extends IOException {
      private static final long serialVersionUID = 1L;

      private ClosedException() {
         super("Preview closed during rendering.");
      }
   }

   record Page(@NonNull ContentSource source, @NonNull Path path, @NonNull HtmlPreviewRenderer renderer) {
      @Nullable
      List<OutlineEntry> computeOutline() {
         try {
            return renderer.computeOutline(source);
         } catch (final IOException ex) {
            // The host handles failures from native and HTML outlines together, after rendering has succeeded.
            throw new UncheckedIOException(ex);
         }
      }
   }

   static boolean supports(final HtmlPreviewRenderer renderer) {
      // Existing contributions can render binary inputs. Only an override opts into a text snapshot for the outline.
      try {
         return renderer.getClass().getMethod("computeOutline", ContentSource.class).getDeclaringClass() != HtmlPreviewRenderer.class;
      } catch (final ReflectiveOperationException | SecurityException | LinkageError ex) {
         Plugin.log().error(ex);
         return false;
      }
   }

   private static final String PAGE_SUFFIX = ".html";

   // All editors share a directory. A stable prefix identifies this editor's revisions without retaining their history.
   private final String pagePrefix = "preview-" + UUID.randomUUID() + "-";
   private final Path directory;
   private @Nullable Page latest;
   private @Nullable Path displayed;
   private @Nullable Path loading;
   private boolean closed;

   OutlinePageCache(final Path directory) {
      this.directory = directory;
   }

   Page render(final HtmlPreviewRenderer renderer, final ContentSource source, final boolean forceCacheUpdate,
         final ThrowingFunction<ContentSource, CharSequence, IOException> renderHtml) throws IOException {
      final Page previous;
      synchronized (this) {
         checkOpen();
         previous = latest;
      }
      final var snapshot = source.snapshot();
      if (!forceCacheUpdate && previous != null && previous.renderer() == renderer && previous.source().path().equals(snapshot.path())
            && previous.source().contentAsString().equals(snapshot.contentAsString()) && Files.isRegularFile(previous.path()))
         return previous;

      final var html = renderHtml.applyOrThrow(snapshot);
      // A slow renderer can outlive the editor. Avoid a disk write when it has already closed.
      checkOpen();
      // A force refresh can change the HTML even with identical source. A new path also isolates concurrent preview hosts.
      Files.createDirectories(directory);
      final var path = Files.createTempFile(directory, pagePrefix, PAGE_SUFFIX);
      final var page = new Page(snapshot, path, renderer);
      final Path retired;
      try {
         Files.writeString(path, html);
         synchronized (this) {
            checkOpen();
            // The previous navigation may still be reading its page until the caller starts the next one.
            // An older superseded navigation may never signal completion.
            retired = loading;
            loading = previous != null && !previous.path().equals(displayed) ? previous.path() : null;
            latest = page;
         }
      } catch (final IOException | RuntimeException ex) {
         delete(path);
         throw ex;
      }
      delete(retired);
      return page;
   }

   private synchronized void checkOpen() throws ClosedException {
      if (closed)
         throw new ClosedException();
   }

   boolean isRetiredPage(final URI current, final URI target, final BiPredicate<URI, URI> sameDocument) {
      if (!"file".equalsIgnoreCase(target.getScheme()) || target.getRawQuery() != null)
         return false;
      final String path = target.getRawPath();
      if (path == null)
         return false;
      final String name = path.substring(path.lastIndexOf('/') + 1);
      if (!name.startsWith(pagePrefix) || !name.endsWith(PAGE_SUFFIX))
         return false;

      // A new page can be rendered before navigation is accepted. The previous file may outlive that transition.
      // Compare the directory without decoding IE's native URL escapes as UTF-8.
      final String active = current.toString();
      final int start = active.lastIndexOf('/') + 1;
      return active.startsWith(pagePrefix, start) && !active.endsWith("/" + name) //
            && sameDocument.test(URI.create(active.substring(0, start) + name), target);
   }

   void loaded(final Path path) {
      final Path oldDisplayed;
      final Path oldLoading;
      synchronized (this) {
         if (latest == null || !latest.path().equals(path) || path.equals(displayed))
            return;
         oldDisplayed = displayed;
         oldLoading = loading;
         displayed = path;
         loading = null;
      }
      delete(oldDisplayed);
      delete(oldLoading);
   }

   @Override
   public void close() {
      final Page last;
      final Path oldDisplayed;
      final Path oldLoading;
      synchronized (this) {
         closed = true;
         last = latest;
         latest = null;
         oldDisplayed = displayed;
         displayed = null;
         oldLoading = loading;
         loading = null;
      }
      delete(oldDisplayed);
      delete(oldLoading);
      if (last != null && !last.path().equals(oldDisplayed)) {
         delete(last.path());
      }
   }

   private static void delete(final @Nullable Path path) {
      if (path == null)
         return;
      try {
         Files.deleteIfExists(path);
      } catch (final IOException | SecurityException ex) {
         Plugin.log().warn(ex, "Cannot remove preview page [" + path + "].");
      }
   }
}
