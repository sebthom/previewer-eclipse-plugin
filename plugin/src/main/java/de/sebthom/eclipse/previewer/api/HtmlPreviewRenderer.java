/*
 * SPDX-FileCopyrightText: © Sebastian Thomschke and contributors.
 * SPDX-FileContributor: Sebastian Thomschke
 * SPDX-License-Identifier: EPL-2.0
 * SPDX-ArtifactOfProjectHomePage: https://github.com/sebthom/previewer-eclipse-plugin
 */
package de.sebthom.eclipse.previewer.api;

import java.io.IOException;
import java.util.List;

import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.ui.services.IDisposable;

/**
 * Specialized renderer that renders the given {@link ContentSource} to an HTML representation.
 *
 * @author Sebastian Thomschke
 */
public interface HtmlPreviewRenderer extends IDisposable {
   void renderToHtml(ContentSource source, Appendable out) throws IOException;

   /**
    * Computes the outline of the given source. Called on a background thread on every render, also when the HTML was served
    * from the render cache and {@link #renderToHtml(ContentSource, Appendable)} was skipped.
    * Each {@link OutlineEntry#targetId()} must be the {@code id} of an element in the HTML produced by
    * {@link #renderToHtml(ContentSource, Appendable)}.
    *
    * @return the top-level outline entries, or null if the renderer provides no outline
    */
   default @Nullable List<OutlineEntry> computeOutline(@SuppressWarnings("unused") final ContentSource source) throws IOException {
      // Optional capability keeps existing renderer contributions compatible.
      return null;
   }

   /**
    * Releases the renderer's resources when the preview hosting it closes.
    * The hosting browser renderer calls this once on the SWT thread; HTML renderers own no controls.
    * A {@link #renderToHtml(ContentSource, Appendable)} call that is already running on a background thread may finish
    * concurrently; do not block waiting for it.
    */
   @Override
   void dispose();
}
