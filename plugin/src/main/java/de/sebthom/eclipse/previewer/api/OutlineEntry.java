/*
 * SPDX-FileCopyrightText: © Sebastian Thomschke and contributors.
 * SPDX-FileContributor: Sebastian Thomschke
 * SPDX-License-Identifier: EPL-2.0
 * SPDX-ArtifactOfProjectHomePage: https://github.com/sebthom/previewer-eclipse-plugin
 */
package de.sebthom.eclipse.previewer.api;

import java.util.List;

import org.eclipse.jdt.annotation.NonNull;

/**
 * An immutable entry of a preview's outline as shown in the Outline view of the Preview Editor.
 *
 * @author Sebastian Thomschke
 *
 * @param label text shown for the entry
 * @param targetId unique identifier within this outline, passed back to {@link PreviewRenderer#revealOutlineEntry(String)}.
 *           Keep it stable across renders to preserve the entry's expansion and selection.
 * @param children nested entries
 */
public record OutlineEntry(@NonNull String label, @NonNull String targetId, @NonNull List<OutlineEntry> children) {

   public OutlineEntry {
      children = List.copyOf(children);
   }

   public OutlineEntry(final String label, final String targetId) {
      this(label, targetId, List.of());
   }
}
