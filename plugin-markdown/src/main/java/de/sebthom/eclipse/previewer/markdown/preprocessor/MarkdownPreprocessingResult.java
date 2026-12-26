/*
 * SPDX-FileCopyrightText: © Sebastian Thomschke and contributors.
 * SPDX-FileContributor: Sebastian Thomschke
 * SPDX-License-Identifier: EPL-2.0
 * SPDX-ArtifactOfProjectHomePage: https://github.com/sebthom/previewer-eclipse-plugin
 */
package de.sebthom.eclipse.previewer.markdown.preprocessor;

import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.eclipse.jdt.annotation.NonNull;

import de.sebthom.eclipse.previewer.api.ContentSource;

/**
 * Carries preprocessed Markdown and replaces each rendered placeholder code block with its diagram.
 *
 * @author Sebastian Thomschke
 */
public record MarkdownPreprocessingResult(@NonNull ContentSource source, @NonNull Map<String, String> htmlReplacements) {

   public static MarkdownPreprocessingResult unchanged(final ContentSource source) {
      return new MarkdownPreprocessingResult(source, Map.of());
   }

   public void applyHtmlReplacements(final StringBuilder html) {
      if (htmlReplacements.isEmpty())
         return;

      String replaced = html.toString();
      for (final var entry : htmlReplacements.entrySet()) {
         replaced = placeholderBlockPattern(entry.getKey()).matcher(replaced).replaceAll(Matcher.quoteReplacement(entry.getValue()));
      }
      html.setLength(0);
      html.append(replaced);
   }

   private static Pattern placeholderBlockPattern(final String placeholder) {
      final var token = "\\s*" + Pattern.quote(placeholder) + "\\s*";
      final var code = "<pre\\b[^>]*>\\s*<code\\b[^>]*>" + token + "</code>\\s*</pre>";
      // GitHub can repeat the indented token in a clipboard attribute. Replace the whole wrapper in that case.
      final var snippet = "<div\\b[^>]*\\sdata-snippet-clipboard-copy-content=\"" + token + "\"[^>]*>\\s*" + code + "\\s*</div>";
      return Pattern.compile(snippet + "|" + code);
   }
}
