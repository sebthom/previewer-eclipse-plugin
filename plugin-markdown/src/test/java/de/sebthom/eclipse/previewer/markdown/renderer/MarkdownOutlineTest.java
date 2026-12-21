/*
 * SPDX-FileCopyrightText: © Sebastian Thomschke and contributors.
 * SPDX-FileContributor: Sebastian Thomschke
 * SPDX-License-Identifier: EPL-2.0
 * SPDX-ArtifactOfProjectHomePage: https://github.com/sebthom/previewer-eclipse-plugin
 */
package de.sebthom.eclipse.previewer.markdown.renderer;

import static org.junit.jupiter.api.Assertions.*;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

import org.eclipse.core.runtime.content.IContentType;
import org.junit.jupiter.api.Test;

import de.sebthom.eclipse.previewer.api.ContentSource;
import de.sebthom.eclipse.previewer.api.OutlineEntry;

/**
 * @author Sebastian Thomschke
 */
class MarkdownOutlineTest {

   private record TestContentSource(String content) implements ContentSource {

      @Override
      public InputStream contentAsInputStream() {
         return new ByteArrayInputStream(content.getBytes(StandardCharsets.UTF_8));
      }

      @Override
      public Reader contentAsReader() {
         return new StringReader(content);
      }

      @Override
      public String contentAsString() {
         return content;
      }

      @Override
      public List<IContentType> contentTypes() {
         return List.of();
      }

      @Override
      public boolean isSnapshot() {
         return true;
      }

      @Override
      public boolean isSynced() {
         return false;
      }

      @Override
      public long lastModified() {
         return 0;
      }

      @Override
      public Path path() {
         return Path.of("outline.md");
      }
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
   void nestsHeadingsByLevel() {
      final var outline = MarkdownOutline.compute("# A\n## A1\n### A1a\n## A2\n# B\n");

      assertEquals(List.of("A", "B"), labels(outline));
      assertEquals(List.of("A1", "A2"), labels(outline.get(0).children()));
      assertEquals(List.of("A1a"), labels(outline.get(0).children().get(0).children()));
      assertTrue(outline.get(1).children().isEmpty());
   }

   @Test
   void attachesHeadingsThatSkipLevelsToTheClosestLowerHeading() {
      final var outline = MarkdownOutline.compute("# A\n### C\n## B\n#### D\n");

      assertEquals(List.of("A"), labels(outline));
      assertEquals(List.of("C", "B"), labels(outline.get(0).children()));
      assertEquals(List.of("D"), labels(outline.get(0).children().get(1).children()));
   }

   @Test
   void startingWithADeeperHeadingStillYieldsTopLevelEntries() {
      assertEquals(List.of("Deep", "Top"), labels(MarkdownOutline.compute("### Deep\n# Top\n")));
   }

   @Test
   void supportsSetextHeadings() {
      final var outline = MarkdownOutline.compute("Title\n=====\n\nSub\n---\n");

      assertEquals(List.of("Title"), labels(outline));
      assertEquals(List.of("Sub"), labels(outline.get(0).children()));
   }

   @Test
   void stripsInlineFormattingButKeepsCodeAndCollapsesWhitespace() {
      final var outline = MarkdownOutline.compute("# Some **bold** _em_ `code()`   [link](http://x.y)  text\n");

      assertEquals(List.of("Some bold em code() link text"), labels(outline));
   }

   @Test
   void ignoresHeadingsInCodeFencesAndFrontMatter() {
      final var outline = MarkdownOutline.compute(
         "---\ntitle: x\n# not a heading\n---\n\n# Real\n\n```md\n# fenced\n```\n\n    # indented\n");

      assertEquals(List.of("Real"), labels(outline));
   }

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

      final var html = new StringBuilder();
      CommonMarkRenderer.INSTANCE.markdownToHTML(new TestContentSource(markdown), html);
      final var htmlIds = new ArrayList<String>();
      final var matcher = Pattern.compile("<h[1-6] id=\"([^\"]*)\"").matcher(html);
      while (matcher.find()) {
         htmlIds.add(matcher.group(1));
      }

      final var entries = new ArrayList<OutlineEntry>();
      flatten(MarkdownOutline.compute(new TestContentSource(markdown)), entries);

      assertEquals(9, htmlIds.size());
      assertEquals(htmlIds, entries.stream().map(OutlineEntry::targetId).toList());
      assertTrue(htmlIds.contains("intro-2"));
   }

   @Test
   void returnsAnEmptyOutlineWithoutHeadings() {
      assertTrue(MarkdownOutline.compute("just text\n\n- a list\n").isEmpty());
   }
}
