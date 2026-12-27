/*
 * SPDX-FileCopyrightText: © Sebastian Thomschke and contributors.
 * SPDX-FileContributor: Sebastian Thomschke
 * SPDX-License-Identifier: EPL-2.0
 * SPDX-ArtifactOfProjectHomePage: https://github.com/sebthom/previewer-eclipse-plugin
 */
package de.sebthom.eclipse.previewer.markdown.renderer;

import static net.sf.jstuff.core.validation.NullAnalysisHelper.asNonNull;

import java.io.IOException;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Consumer;

import org.commonmark.ext.autolink.AutolinkExtension;
import org.commonmark.ext.footnotes.FootnoteDefinition;
import org.commonmark.ext.footnotes.FootnoteReference;
import org.commonmark.ext.footnotes.FootnotesExtension;
import org.commonmark.ext.front.matter.YamlFrontMatterExtension;
import org.commonmark.ext.gfm.alerts.AlertsExtension;
import org.commonmark.ext.gfm.strikethrough.StrikethroughExtension;
import org.commonmark.ext.gfm.tables.TablesExtension;
import org.commonmark.ext.heading.anchor.IdGenerator;
import org.commonmark.ext.image.attributes.ImageAttributesExtension;
import org.commonmark.ext.ins.InsExtension;
import org.commonmark.ext.task.list.items.TaskListItemsExtension;
import org.commonmark.node.AbstractVisitor;
import org.commonmark.node.Code;
import org.commonmark.node.CustomBlock;
import org.commonmark.node.CustomNode;
import org.commonmark.node.HardLineBreak;
import org.commonmark.node.Heading;
import org.commonmark.node.Node;
import org.commonmark.node.SoftLineBreak;
import org.commonmark.node.Text;
import org.commonmark.parser.Parser;
import org.commonmark.renderer.html.HtmlRenderer;
import org.eclipse.jdt.annotation.Nullable;

import de.sebthom.eclipse.previewer.api.ContentSource;

/**
 * Parses Markdown for HTML rendering and outline extraction with the same CommonMark extensions.
 *
 * @author Sebastian Thomschke
 */
public class CommonMarkRenderer implements MarkdownRenderer {

   public static final CommonMarkRenderer INSTANCE = new CommonMarkRenderer();

   static void forEachBodyHeading(final Node document, final Consumer<Heading> visitor) {
      document.accept(new AbstractVisitor() {
         @Override
         public void visit(final CustomBlock block) {
            // Referenced definitions render after the body and unused ones disappear. Neither consumes a body ID.
            if (!(block instanceof FootnoteDefinition)) {
               super.visit(block);
            }
         }

         @Override
         public void visit(final Heading heading) {
            visitor.accept(heading);
         }
      });
   }

   /**
    * HTML and outline traversal must assign the same IDs in heading order.
    */
   static final class HeadingIds {
      private final IdGenerator generator = IdGenerator.builder().build();
      private final Set<String> used = new HashSet<>();
      private @Nullable Set<String> reservedForHeadings;

      String next(final Heading heading, final @Nullable StringBuilder label) {
         // Match HeadingAnchorExtension's text and code extraction. Math and breaks only affect the visible label.
         final var idText = new StringBuilder();
         heading.accept(new AbstractVisitor() {
            private void append(final String literal) {
               idText.append(literal);
               appendLabel(literal);
            }

            private void appendLabel(final String literal) {
               if (label != null) {
                  label.append(literal);
               }
            }

            @Override
            public void visit(final Text text) {
               append(asNonNull(text.getLiteral()));
            }

            @Override
            public void visit(final Code code) {
               append(asNonNull(code.getLiteral()));
            }

            @Override
            public void visit(final CustomNode node) {
               if (node instanceof final GitHubMathExtension.MathLiteral math) {
                  appendLabel(asNonNull(math.literal()));
               } else {
                  super.visit(node);
               }
            }

            @Override
            public void visit(final SoftLineBreak softLineBreak) {
               appendLabel(" ");
            }

            @Override
            public void visit(final HardLineBreak hardLineBreak) {
               appendLabel(" ");
            }
         });

         // IdGenerator lowercases with the JVM locale, which can turn "Intro" into a different anchor than GitHub's.
         final String base = idText.toString().trim().toLowerCase(Locale.ROOT);
         // CommonMark counts each base separately. A repeated "X" can already have claimed the literal "X-1".
         String id;
         do {
            id = generator.generateId(base);
         }
         while (!used.add(id));
         // A heading rendered inside a definition can precede a nested footnote reference.
         final var reserved = reservedForHeadings;
         if (reserved != null) {
            reserved.add(id);
         }
         return id;
      }

      String footnoteId(final Node node, final String id) {
         var reserved = reservedForHeadings;
         if (reserved == null) {
            // A reference may precede a conflicting heading. Look ahead only in documents with footnotes, once per render.
            var root = node;
            for (var parent = node.getParent(); parent != null; parent = parent.getParent()) {
               root = parent;
            }
            final var headings = new HeadingIds();
            forEachBodyHeading(root, heading -> headings.next(heading, null));
            reservedForHeadings = reserved = headings.used;
         }
         // A colon cannot occur in a generated heading ID. Leave other targets intact and reserve them for the footer,
         // where a rendered footnote can itself contain a heading.
         final String target = reserved.contains(id) ? "footnote:" + id : id;
         used.add(target);
         return target;
      }
   }

   private final Parser parser;
   private final HtmlRenderer renderer;

   protected CommonMarkRenderer() {
      final var extensions = List.of( //
         AlertsExtension.create(), //
         AutolinkExtension.create(), //
         FootnotesExtension.create(), //
         GitHubMathExtension.create(), //
         ImageAttributesExtension.create(), //
         InsExtension.create(), //
         StrikethroughExtension.create(), //
         TablesExtension.create(), //
         TaskListItemsExtension.create(), //
         YamlFrontMatterExtension.create());
      parser = Parser.builder().extensions(extensions).build();
      renderer = HtmlRenderer.builder().extensions(extensions).attributeProviderFactory(context -> {
         final var ids = new HeadingIds();
         return (node, tagName, attributes) -> {
            if (node instanceof final Heading heading) {
               attributes.put("id", ids.next(heading, null));
               // An earlier raw HTML element can have the same ID. The outline should reveal the Markdown heading.
               attributes.put("data-previewer-heading", "true");
            } else if (node instanceof FootnoteReference || node instanceof FootnoteDefinition) {
               attributes.computeIfPresent("id", (key, id) -> ids.footnoteId(node, id));
               attributes.computeIfPresent("href", (key, href) -> "#" + ids.footnoteId(node, href.substring(1)));
            }
         };
      }).build();
   }

   /**
    * Parses the Markdown exactly as {@link #markdownToHTML(ContentSource, Appendable)} does, so derived structures such as the
    * outline agree with the rendered HTML.
    */
   Node parse(final ContentSource source) throws IOException {
      try (var reader = source.contentAsReader()) {
         return asNonNull(parser.parseReader(reader));
      }
   }

   @Override
   public void markdownToHTML(final ContentSource source, final Appendable out) throws IOException {
      renderer.render(parse(source), out);
   }
}
