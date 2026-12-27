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
    * Override for text documents to provide an outline to the Preview Editor. The editor supplies an immutable text snapshot
    * to both this method and {@link #renderToHtml(ContentSource, Appendable)}. It requests the outline on the render thread,
    * even when it can reuse the previous HTML for this snapshot. The Preview view skips this method.
    * Each {@link OutlineEntry#targetId()} must uniquely identify an element in the generated HTML.
    *
    * @return the top-level outline entries, or null if the renderer provides no outline
    */
   @SuppressWarnings("unused")
   default @Nullable List<OutlineEntry> computeOutline(final ContentSource source) throws IOException {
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
