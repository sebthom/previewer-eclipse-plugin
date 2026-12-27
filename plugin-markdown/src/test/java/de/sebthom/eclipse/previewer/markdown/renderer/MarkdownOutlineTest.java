/*
 * SPDX-FileCopyrightText: © Sebastian Thomschke and contributors.
 * SPDX-FileContributor: Sebastian Thomschke
 * SPDX-License-Identifier: EPL-2.0
 * SPDX-ArtifactOfProjectHomePage: https://github.com/sebthom/previewer-eclipse-plugin
 */
package de.sebthom.eclipse.previewer.markdown.renderer;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import de.sebthom.eclipse.previewer.api.OutlineEntry;
import de.sebthom.eclipse.previewer.util.ContentSources.ContentSourceSnapshot;

/**
 * Checks the Markdown heading hierarchy, labels and target IDs against the rendered HTML.
 *
 * @author Sebastian Thomschke
 */
class MarkdownOutlineTest {

   private static ContentSourceSnapshot source(final String markdown) {
      return new ContentSourceSnapshot(Path.of("outline.md"), markdown, 0, List.of());
   }

   private static String render(final ContentSourceSnapshot source) throws IOException {
      final var html = new StringBuilder();
      CommonMarkRenderer.INSTANCE.markdownToHTML(source, html);
      return html.toString();
   }

   private static List<OutlineEntry> outlineOf(final String markdown) throws IOException {
      return MarkdownOutline.compute(source(markdown));
   }

   private static void flatten(final List<OutlineEntry> entries, final List<OutlineEntry> out) {
      for (final var entry : entries) {
         out.add(entry);
         flatten(entry.children(), out);
      }
   }

   private static List<String> labels(final List<OutlineEntry> entries) {
      return entries.stream().map(OutlineEntry::label).toList();
   }

   @Test
   void nestsHeadingsByLevel() throws IOException {
      final var outline = outlineOf("# A\n## A1\n### A1a\n## A2\n# B\n");

      assertEquals(List.of("A", "B"), labels(outline));
      assertEquals(List.of("A1", "A2"), labels(outline.get(0).children()));
      assertEquals(List.of("A1a"), labels(outline.get(0).children().get(0).children()));
      assertTrue(outline.get(1).children().isEmpty());
   }

   @Test
   void attachesHeadingsThatSkipLevelsToTheClosestLowerHeading() throws IOException {
      final var outline = outlineOf("# A\n### C\n## B\n#### D\n");

      assertEquals(List.of("A"), labels(outline));
      assertEquals(List.of("C", "B"), labels(outline.get(0).children()));
      assertEquals(List.of("D"), labels(outline.get(0).children().get(1).children()));
   }

   @Test
   void startingWithADeeperHeadingStillYieldsTopLevelEntries() throws IOException {
      assertEquals(List.of("Deep", "Top"), labels(outlineOf("### Deep\n# Top\n")));
   }

   @Test
   void supportsSetextHeadings() throws IOException {
      final var outline = outlineOf("Title\n=====\n\nSub\n---\n");

      assertEquals(List.of("Title"), labels(outline));
      assertEquals(List.of("Sub"), labels(outline.get(0).children()));
   }

   @Test
   void stripsInlineFormattingButKeepsCodeAndCollapsesWhitespace() throws IOException {
      final var outline = outlineOf("# Some **bold** _em_ `code()`   [link](http://x.y)  text\n");

      assertEquals(List.of("Some bold em code() link text"), labels(outline));
   }

   @Test
   void ignoresHeadingsInCodeFencesAndFrontMatter() throws IOException {
      final var outline = outlineOf("---\ntitle: x\n# not a heading\n---\n\n# Real\n\n```md\n# fenced\n```\n\n    # indented\n");

      assertEquals(List.of("Real"), labels(outline));
   }

   @Test
   void marksOnlyTheMarkdownHeadingWhenRawHtmlUsesTheSameId() throws IOException {
      final var source = source("<h1 id=\"intro\">Raw</h1>\n\n# Intro\n");
      final var html = render(source);
      assertTrue(html.contains("<h1 id=\"intro\">Raw</h1>"), html);
      assertTrue(html.contains("<h1 id=\"intro\" data-previewer-heading=\"true\">Intro</h1>"), html);
      assertEquals(List.of(new OutlineEntry("Intro", "intro")), MarkdownOutline.compute(source));
   }

   @SuppressWarnings("null")
   @Test
   void targetIdsMatchTheRenderedHtmlIncludingDuplicates() throws IOException {
      final var markdown = """
         # Intro
         ## Setup & Run
         ## Setup & Run
         # Intro
         ## `Code` Title
         # Über Größe
         #
         # Intro
         > ## Quoted
         """;

      final var source = source(markdown);
      final var html = render(source);
      final var htmlIds = new ArrayList<String>();
      final var matcher = Pattern.compile("<h[1-6] id=\"([^\"]*)\"").matcher(html);
      while (matcher.find()) {
         htmlIds.add(matcher.group(1));
      }

      final var entries = new ArrayList<OutlineEntry>();
      flatten(MarkdownOutline.compute(source), entries);

      assertEquals(9, htmlIds.size());
      assertEquals(htmlIds, entries.stream().map(OutlineEntry::targetId).toList());
      assertTrue(htmlIds.contains("intro-2"));
   }

   @Test
   void keepsMathInLabelsWithoutChangingAnchorText() throws IOException {
      final var outline = outlineOf("# $x$\n# Solve $$y$$ now\n");
      assertEquals(List.of("x", "Solve y now"), labels(outline));
      assertEquals("id", outline.get(0).targetId());
      assertEquals("solve--now", outline.get(1).targetId());
   }

   @Test
   void avoidsCollisionsBetweenRepeatedAndNumberedHeadings() throws IOException {
      final String markdown = "# X\n# X\n# X-1\n# X-1\n# X\n";
      final var source = source(markdown);
      final var html = render(source);
      final var ids = Pattern.compile("<h1 id=\"([^\"]*)\"").matcher(html).results().map(match -> match.group(1)).toList();
      assertEquals(List.of("x", "x-1", "x-1-1", "x-1-2", "x-2"), ids);
      assertEquals(ids, MarkdownOutline.compute(source).stream().map(OutlineEntry::targetId).toList());
   }

   @ParameterizedTest
   @ValueSource(strings = {"Text[^1]", "Text"})
   void skipsHeadingsInReferencedAndUnusedFootnotes(final String text) throws IOException {
      final var source = source(text + "\n\n[^1]: ## Details\n\n## Details!\n");
      final var html = render(source);
      assertTrue(html.contains("<h2 id=\"details\" data-previewer-heading=\"true\">Details!</h2>"), html);
      assertEquals(List.of(new OutlineEntry("Details!", "details")), MarkdownOutline.compute(source));
   }

   private static void assertUniqueIds(final String html, final int expectedCount) {
      final var ids = Pattern.compile(" id=\"([^\"]+)\"").matcher(html).results().map(match -> match.group(1)).toList();
      assertEquals(expectedCount, ids.size(), html);
      assertEquals(expectedCount, ids.stream().distinct().count(), html);
   }

   @Test
   void keepsFootnoteLinksDistinctFromHeadingAnchors() throws IOException {
      final var source = source("Text[^1] again[^1]\n\n# fnref-1\n# fn-1\n\n[^1]: Note\n");
      final var html = render(source);
      assertTrue(html.contains("<h1 id=\"fnref-1\" data-previewer-heading=\"true\">fnref-1</h1>"), html);
      assertTrue(html.contains("<h1 id=\"fn-1\" data-previewer-heading=\"true\">fn-1</h1>"), html);
      assertUniqueIds(html, 5);
      assertTrue(html.contains("id=\"fnref-1-2\""), "Keep the second, non-conflicting reference addressable by existing links");

      final var note = Pattern.compile("<li id=\"([^\"]+)\"").matcher(html);
      assertTrue(note.find(), html);
      final var references = Pattern.compile("<a href=\"#([^\"]+)\" id=\"([^\"]+)\" data-footnote-ref").matcher(html);
      for (int index = 0; index < 2; index++) {
         assertTrue(references.find(), html);
         assertEquals(note.group(1), references.group(1));
         assertTrue(html.contains("href=\"#" + references.group(2) + "\" class=\"footnote-backref\""), html);
      }
   }

   @Test
   void preservesExplicitLinksToNonConflictingFootnotes() throws IOException {
      final var html = render(source("[Jump](#fn-1) and text[^1]\n\n[^1]: Note\n\n[^unused]: # fn-1\n"));
      assertTrue(html.contains("href=\"#fn-1\">Jump</a>"), html);
      assertTrue(html.contains("<li id=\"fn-1\">"), html);
      assertTrue(html.contains("id=\"fnref-1\""), html);
   }

   @Test
   void keepsRenderedFootnoteHeadingsDistinctFromFootnoteTargets() throws IOException {
      final var html = render(source("Text[^1]\n\n[^1]: # fn-1\n"));
      assertUniqueIds(html, 3);
   }

   @Test
   void returnsAnEmptyOutlineWithoutHeadings() throws IOException {
      assertTrue(outlineOf("just text\n\n- a list\n").isEmpty());
   }
}
