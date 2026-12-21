/*
 * SPDX-FileCopyrightText: © Sebastian Thomschke and contributors.
 * SPDX-FileContributor: Sebastian Thomschke
 * SPDX-License-Identifier: EPL-2.0
 * SPDX-ArtifactOfProjectHomePage: https://github.com/sebthom/previewer-eclipse-plugin
 */
package de.sebthom.eclipse.previewer.api;

import java.util.List;

/**
 * An immutable entry of a preview's outline as shown in the Outline view of the Preview Editor.
 *
 * @author Sebastian Thomschke
 *
 * @param label text shown for the entry
 * @param targetId renderer-defined identifier passed back to {@link PreviewRenderer#revealOutlineEntry(String)}
 * @param children nested entries
 */
public record OutlineEntry(String label, String targetId, List<OutlineEntry> children) {

   public OutlineEntry {
      children = List.copyOf(children);
   }

   public OutlineEntry(final String label, final String targetId) {
      this(label, targetId, List.of());
   }
}
