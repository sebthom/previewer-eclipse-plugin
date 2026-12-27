/*
 * SPDX-FileCopyrightText: © Sebastian Thomschke and contributors.
 * SPDX-FileContributor: Sebastian Thomschke
 * SPDX-License-Identifier: EPL-2.0
 * SPDX-ArtifactOfProjectHomePage: https://github.com/sebthom/previewer-eclipse-plugin
 */
package de.sebthom.eclipse.previewer.markdown.renderer;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import de.sebthom.eclipse.previewer.api.ContentSource;
import de.sebthom.eclipse.previewer.api.OutlineEntry;

/**
 * Builds the heading outline of a Markdown document using the same anchor IDs as {@link CommonMarkRenderer}.
 *
 * @author Sebastian Thomschke
 */
public final class MarkdownOutline {

   private static final class Node {
      final int level;
      final String label;
      final String id;
      final List<Node> children = new ArrayList<>();

      Node(final int level, final String label, final String id) {
         this.level = level;
         this.label = label;
         this.id = id;
      }

      OutlineEntry toEntry() {
         return new OutlineEntry(label, id, children.stream().map(Node::toEntry).toList());
      }
   }

   public static List<OutlineEntry> compute(final ContentSource source) throws IOException {
      final var document = CommonMarkRenderer.INSTANCE.parse(source);
      final var ids = new CommonMarkRenderer.HeadingIds();
      final var roots = new ArrayList<Node>();
      final var parents = new ArrayList<Node>();

      CommonMarkRenderer.forEachBodyHeading(document, heading -> {
         final var label = new StringBuilder();
         final String id = ids.next(heading, label);
         final String text = label.toString().replaceAll("\\s+", " ").trim();
         final var node = new Node(heading.getLevel(), text.isEmpty() ? "(empty heading)" : text, id);

         // A heading that skips a level attaches to the closest previous heading with a lower level.
         while (!parents.isEmpty() && parents.get(parents.size() - 1).level >= node.level) {
            parents.remove(parents.size() - 1);
         }
         if (parents.isEmpty()) {
            roots.add(node);
         } else {
            parents.get(parents.size() - 1).children.add(node);
         }
         parents.add(node);
      });

      return roots.stream().map(Node::toEntry).toList();
   }

   private MarkdownOutline() {
   }
}
