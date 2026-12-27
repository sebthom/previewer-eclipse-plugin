/*
 * SPDX-FileCopyrightText: © Sebastian Thomschke and contributors.
 * SPDX-FileContributor: Sebastian Thomschke
 * SPDX-License-Identifier: EPL-2.0
 * SPDX-ArtifactOfProjectHomePage: https://github.com/sebthom/previewer-eclipse-plugin
 */
package de.sebthom.eclipse.previewer.ui;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

/**
 * Checks that outline target IDs stay inside a single JavaScript string literal.
 *
 * @author Sebastian Thomschke
 */
class BrowserWrapperJsLiteralTest {

   @Test
   void keepsPlainIdsReadable() {
      assertEquals("'my-heading_1'", BrowserWrapper.toJsStringLiteral("my-heading_1"));
      assertEquals("'über'", BrowserWrapper.toJsStringLiteral("über"));
   }

   @Test
   void escapesCharactersThatCouldBreakOutOfTheLiteral() {
      assertEquals("'a\\'b\\\\c\\nd\\re'", BrowserWrapper.toJsStringLiteral("a'b\\c\nd\re"));
      assertEquals("'\\u003c/script\\u003e'", BrowserWrapper.toJsStringLiteral("</script>"));
      assertEquals("'\\u2028\\u0000'", BrowserWrapper.toJsStringLiteral("\u2028\u0000"));
   }
}
