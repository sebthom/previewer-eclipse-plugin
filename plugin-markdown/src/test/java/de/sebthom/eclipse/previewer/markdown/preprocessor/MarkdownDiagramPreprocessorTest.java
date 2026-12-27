/*
 * SPDX-FileCopyrightText: © Sebastian Thomschke and contributors.
 * SPDX-FileContributor: Sebastian Thomschke
 * SPDX-License-Identifier: EPL-2.0
 * SPDX-ArtifactOfProjectHomePage: https://github.com/sebthom/previewer-eclipse-plugin
 */
package de.sebthom.eclipse.previewer.markdown.preprocessor;

import static org.junit.jupiter.api.Assertions.*;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

import org.eclipse.core.runtime.content.IContentType;
import org.eclipse.jdt.annotation.NonNull;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import de.sebthom.eclipse.previewer.api.ContentSource;
import de.sebthom.eclipse.previewer.api.OutlineEntry;
import de.sebthom.eclipse.previewer.markdown.preprocessor.MarkdownDiagramPreprocessor.DiagramType;
import de.sebthom.eclipse.previewer.markdown.renderer.CommonMarkRenderer;
import de.sebthom.eclipse.previewer.markdown.renderer.MarkdownOutline;

/**
 * Verifies diagram fence detection, Markdown block boundaries, and the no-op path when preprocessing is disabled.
 *
 * @author Sebastian Thomschke
 */
class MarkdownDiagramPreprocessorTest {

   private record TestContentSource(@NonNull String content, boolean failWhenRead) implements ContentSource {

      TestContentSource(final String content) {
         this(content, false);
      }

      private void assertReadable() {
         if (failWhenRead)
            throw new AssertionError("Disabled preprocessing must not read the source.");
      }

      @Override
      public InputStream contentAsInputStream() {
         assertReadable();
         return new ByteArrayInputStream(content.getBytes(StandardCharsets.UTF_8));
      }

      @Override
      public Reader contentAsReader() {
         assertReadable();
         return new StringReader(content);
      }

      @Override
      public String contentAsString() {
         assertReadable();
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
         return Path.of("diagram.md");
      }
   }

   @Test
   void replacesPikchrFenceAndPreservesLayoutModifiers() throws Exception {
      final var source = new TestContentSource("~~~PiKcHr toggle center\nbox \"Hello\"\n~~~\n");
      final var html = renderPikchr(source);
      assertTrue(html.contains("previewer-pikchr-center"));
      assertTrue(html.contains("window.previewerPikchrRuntimePromise"));
      assertFalse(html.contains("~~~PiKcHr"));
   }

   @ParameterizedTest
   @ValueSource(strings = {"", "  "})
   void replacesTheWholeGitHubCodeBlockWithoutCopyingMarkupIntoItsAttributes(final String indent) throws IOException {
      final var source = new TestContentSource("~~~pikchr\r\nbox\r\n" + indent + "~~~");
      final var result = MarkdownDiagramPreprocessor.preprocess(source, Set.of(DiagramType.PIKCHR), false);
      final var token = result.htmlReplacements().keySet().iterator().next();
      assertEquals("~~~\r\n" + indent + token + "\r\n" + indent + "~~~", result.source().contentAsString());
      final var html = new StringBuilder("""
         <div class="snippet-clipboard-content notranslate" data-snippet-clipboard-copy-content="%s">
         <pre class="notranslate"><code>%s
         </code></pre></div>""".formatted(indent + token, indent + token));
      result.applyHtmlReplacements(html);
      assertEquals(result.htmlReplacements().get(token), html.toString());
   }

   private static String renderPikchr(final ContentSource source) throws IOException {
      final var result = MarkdownDiagramPreprocessor.preprocess(source, Set.of(DiagramType.PIKCHR), false);
      assertNotSame(source, result.source());
      assertTrue(result.source().contentAsString().contains("PREVIEWER_DIAGRAM_BLOCK_"));
      final var html = new StringBuilder();
      CommonMarkRenderer.INSTANCE.markdownToHTML(result.source(), html);
      result.applyHtmlReplacements(html);
      assertTrue(html.indexOf("previewer-pikchr-diagram") >= 0);
      assertEquals(-1, html.indexOf("<pre>"));
      assertEquals(-1, html.indexOf("PREVIEWER_DIAGRAM_BLOCK_"));
      return html.toString();
   }

   @Test
   void keepsAnAdjacentSetextHeadingAndItsDuplicateAlignedWithTheOutline() throws IOException {
      final var source = new TestContentSource("~~~pikchr\nbox\n~~~\nTitle\n===\n# Title\n");
      final var outline = MarkdownOutline.compute(source);
      assertEquals(List.of(new OutlineEntry("Title", "title"), new OutlineEntry("Title", "title-1")), outline);

      final var html = renderPikchr(source);
      final var headings = Pattern.compile("<h1 id=\"([^\"]+)\"[^>]*>(.*?)</h1>", Pattern.DOTALL).matcher(html);
      for (final var entry : outline) {
         assertTrue(headings.find());
         assertEquals(entry.targetId(), headings.group(1));
         assertEquals(entry.label(), headings.group(2));
      }
      assertFalse(headings.find());
      assertTrue(html.indexOf("previewer-pikchr-diagram") < html.indexOf("<h1 "));
   }

   @Test
   void keepsTheDiagramOutsideAdjacentBlockQuotes() throws IOException {
      final var html = renderPikchr(new TestContentSource("> Before\n~~~pikchr\nbox\n~~~\n> After\n"));
      final int diagram = html.indexOf("previewer-pikchr-diagram");
      assertTrue(html.indexOf("</blockquote>") >= 0 && html.indexOf("</blockquote>") < diagram);
      assertTrue(html.lastIndexOf("<blockquote>") > diagram);
   }

   @Test
   void keepsATightListWithADiagramItem() throws IOException {
      final var html = renderPikchr(new TestContentSource("- First\n- ~~~pikchr\n  box\n  ~~~\n- Last\n"));
      final int diagram = html.indexOf("previewer-pikchr-diagram");
      assertTrue(html.substring(0, diagram).contains("<li>First</li>\n<li>"));
      assertTrue(html.substring(diagram).contains("</li>\n<li>Last</li>"));
   }

   @Test
   void leavesPikchrAndPicFencesUntouchedWhenNotSelected() throws Exception {
      final var pikchrSource = new TestContentSource("```pikchr\nbox\n```\n");
      final var picSource = new TestContentSource("```pic\nbox\n```\n");

      assertSame(pikchrSource, MarkdownDiagramPreprocessor.preprocess(pikchrSource, Set.of(DiagramType.GRAPHVIZ, DiagramType.PLANTUML),
         false).source());
      assertSame(picSource, MarkdownDiagramPreprocessor.preprocess(picSource, Set.of(DiagramType.values()), false).source());
   }

   @Test
   void doesNotReadSourceWhenAllPreprocessingIsDisabled() throws Exception {
      final var source = new TestContentSource("```pikchr\nbox\n```\n", true);

      assertSame(source, MarkdownDiagramPreprocessor.preprocess(source, Set.of(), false).source());
   }
}
