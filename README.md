# previewer-eclipse-plugin

[![Build Status](https://github.com/sebthom/previewer-eclipse-plugin/actions/workflows/build.yml/badge.svg)](https://github.com/sebthom/previewer-eclipse-plugin/actions/workflows/build.yml)
[![Contributor Covenant](https://img.shields.io/badge/Contributor%20Covenant-v2.1%20adopted-ff69b4.svg)](CODE_OF_CONDUCT.md)
[![License](https://img.shields.io/github/license/sebthom/previewer-eclipse-plugin.svg?color=blue)](LICENSE.txt)
[![Eclipse Marketplace](https://img.shields.io/eclipse-marketplace/dt/previewer-plugin?logo=eclipse&label=Downloads)](https://marketplace.eclipse.org/content/previewer-plugin)


**Feedback and high-quality pull requests are  highly welcome!**

1. [What is it?](#what-is-it)
1. [Installation](#installation)
1. [Adding support for other formats](#extending)
1. [Building from Sources](#building)
1. [Acknowledgement](#acknowledgement)
1. [License](#license)


## <a name="what-is-it"></a>What is it?

This **extensible** [EclipseⓇ](https://eclipse.org) plugin contributes a new **Preview** view that displays rendered versions of files
opened in text editors.

This plugin is best used together with the [TM4E incl. Language Pack](https://github.com/eclipse/tm4e)
and [Extra Syntax Highlighting Plugin](https://github.com/sebthom/extra-syntax-highlighting-eclipse-plugin)
which provide syntax highlighting for the supported source files.

The following formats are supported out of the box:
- CSV and TSV files
- [Draw.io](https://www.drawio.com/) diagrams
- [GitHub flavored Markdown (GFM)](https://github.github.com/gfm/), including:
    - Syntax highlighting for explicitly labelled fenced code blocks when using the local CommonMark renderer
    - [Mermaid](https://mermaid.js.org/) fenced blocks: `mermaid`
    - [Pikchr](https://pikchr.org/) fenced blocks: `pikchr`\
      The optional `center`, `float-left`, `float-right`, and `indent` layout modifiers are supported after the language name.
    - [PlantUML](https://plantuml.com/) fenced blocks: `plantuml`, `puml`, `iuml`, `pu`
    - Graphviz [DOT](https://graphviz.org/doc/info/lang.html) fenced blocks: `dot`, `graphviz`\
      Embedded DOT blocks use the Graphviz renderer selected in the Eclipse preferences: bundled viz.js or an external
      `dot` executable.
    - [TeX/LaTeX math](https://docs.github.com/en/get-started/writing-on-github/working-with-advanced-formatting/writing-mathematical-expressions) in GitHub's inline, display, and fenced `math` forms\
      Math is rendered locally with the bundled [MathJax](https://www.mathjax.org/) when Eclipse uses a modern browser backend.\
      On Windows, select *Microsoft Edge WebView2* in the Preview preference page; the legacy Internet Explorer
      browser backend cannot run MathJax and displays the TeX source instead.
- Graphviz [DOT](https://graphviz.org/doc/info/lang.html) diagrams
- HTML
- JSON, JSONC and JSON5 files with a filterable native tree preview (JSON5 support is best effort)
- [Mermaid](https://mermaid.js.org/) diagrams
- [Pikchr](https://pikchr.org/) diagrams\
  Pikchr is rendered locally with the bundled WebAssembly runtime when Eclipse uses a modern browser backend.\
  On Windows, select *Microsoft Edge WebView2* in the Preview preference page; the legacy Internet Explorer
  browser backend cannot run the bundled runtime.
- [PlantUML](https://plantuml.com/) diagrams
- [Scalable Vector Graphics (SVG)](https://en.wikipedia.org/wiki/SVG)
- Terrastruct [D2](https://d2lang.com/) diagrams (requires `d2` executable from https://github.com/terrastruct/d2/releases installed locally)
- TextMate grammars (requires the [Eclipse TM4E](https://github.com/eclipse-tm4e/tm4e) plugin)

When a file supports multiple previews, use **Preview as** in the Preview view or Preview Editor to choose one.
For example, a TextMate `.tmLanguage.json` file can be shown as **TextMate Grammar** or **JSON Tree**.
The choice is remembered per file while that view or editor remains open; **Automatic** restores the default selection.

### Outline

The Preview Editor provides content for Eclipse's **Outline** view.
For Markdown files it lists the headings, including inline math.
Select a heading to scroll the preview to that section.
Refreshing the same document preserves expansion and selection for headings that keep their IDs.
The outline skips headings inside footnote definitions and headings written as raw HTML (e.g. `<h2>`).

If you follow a web link inside Preview, outline navigation stops until the generated preview is shown again.
Use the browser's **Back** action or **Refresh** to return to the preview.
The Preview view keeps using the outline of the linked text editor.

### JSON preview

The JSON preview shows a read-only tree in both the Preview view and the Preview Editor.
The preview offers filtering by key or value, colors for different value types, and actions to copy values,
subtrees, or JSON Pointers.
Double-click a key or value to select it in the source editor.
Navigation is not available when previewing a compare editor.

Fonts and colors can be customized under
**General > Appearance > Colors and Fonts > Previewer > JSON**.

Comments, trailing commas, hexadecimal numbers and common JSON5 syntax are accepted in `.json`, `.jsonc` and `.json5` files.
JSON5 support is best effort; some syntax is unsupported or interpreted differently.
Continued strings retain their line breaks in the preview and copied values.
Copied subtrees preserve numeric spelling and can contain extended JSON syntax.

### Opening web links

Enable **Open HTTP and HTTPS links in the external web browser** on the **Previewer** preference page to open web links
using the external browser configured under **General > Web Browser**.
The option is disabled by default to preserve embedded navigation.
While it is disabled, links keep their native behavior.
Changes take effect on the next link click without restarting Eclipse.

Text links, SVG links, and client-side image-map links in the main document use this setting.
Page click handlers can cancel navigation or change the destination.
Form submissions, server-side image maps (`<img ismap>`), and direct URL changes made by page scripts retain their
native navigation.
If Eclipse does not pick up a link click, the link opens inside Preview instead.

Previews gain external link handling once the page content is available.
Clicks before that navigate inside Preview.
Loading an embedded frame does not open an external browser.
Links inside embedded frames retain their native navigation.

This is useful for sites that require an existing browser login or redirect through HTTP, which macOS App Transport
Security can block in the embedded browser.
Local file links and same-document anchors retain their existing behavior.

### Markdown rendering

By default, Markdown previews are rendered locally with CommonMark for privacy: their source is not sent to the GitHub
API.
To use another mode, select the **Markdown Renderer** on the **Preview > Markdown** preference page:

- **CommonMark (= offline rendering)** - the default; renders Markdown locally without using the GitHub API.
- **GitHub Markdown API (= online rendering)** - uses the configured GitHub API for every Markdown preview.\
  An API token is not required for public content, but it is recommended for either GitHub mode because authenticated
  requests have a much higher [REST API rate limit](https://docs.github.com/en/rest/using-the-rest-api/rate-limits-for-the-rest-api).
  Configure it using **API Token** on the same preference page.\
  The **Use CommonMark renderer when offline or GitHub Markdown API is unavailable** preference makes either GitHub
  mode fall back to CommonMark when the API is unavailable.
  This fallback is enabled by default.
- **Automatic (= GitHub API for non-ignored files in GitHub repositories)** - uses the GitHub API only for existing,
  non-ignored files in repositories with a `github.com` remote, and CommonMark for all other files.\
  Automatic mode also falls back to CommonMark when JGit is unavailable or the repository status cannot be determined.\
  Note that Git treats indexed files as non-ignored, even when a later ignore rule matches them.

### Examples

#### Markdown

![](src/site/img/screen_markdown.png)

#### Graphviz

![](src/site/img/screen_graphviz.png)

#### JSON

![](src/site/img/screen_json.png)

#### TextMate Grammar

![](src/site/img/screen_textmate.png)


## <a name="installation"></a>Installation

To install the plugin into an existing Eclipse installation do:
1. Within Eclipse go to: Help -> Install New Software...
1. Enter the following update site URL: https://raw.githubusercontent.com/sebthom/previewer-eclipse-plugin/updatesite
1. Select the `Previewer` feature to install.
1. Ensure that the option `Contact all update sites during install to find required software` is enabled.
1. Click `Next` twice.
1. Read/accept the license terms and click `Finish`.
1. Eclipse will now download the necessary files in the background.
1. When the download has finished, Eclipse will ask about installing unsigned content. You need to accept if you want to
1. After installation you will be prompted for a restart of Eclipse, which is recommended.


## <a id="extending"></a>Adding support for other formats

The plugin provides extension points that allow registration of additional renderers to support more file formats.
If you are new to Eclipse plugin development please consult https://github.com/eclipse-platform/eclipse.platform/blob/master/docs/FAQ/FAQ_What_are_extensions_and_extension_points.md
for more details about extension points.

1. The `htmlPreviewerRenderer` extension point allows to register classes implementing [de.sebthom.eclipse.previewer.api.HtmlPreviewRenderer](plugin/src/main/java/de/sebthom/eclipse/previewer/api/HtmlPreviewRenderer.java):
   HtmlPreviewRenderer are used to render source files to a HTML representation. The renderer plugin display the generated HTML inside managed browser component.
   ```xml
   <extension point="de.sebthom.eclipse.previewer.renderers">
      <htmlPreviewRenderer class="com.example.ConfigHtmlPreviewRenderer" file-extensions="cfg,ini" file-pattern="**/.cfg/_config_rc" file-names="CONFIG_RC" />
   </extension>
   ```

1. The `previewerRenderer` extension point allows to register classes implementing [de.sebthom.eclipse.previewer.api.PreviewRenderer](plugin/src/main/java/de/sebthom/eclipse/previewer/api/PreviewRenderer.java):
   If rendering to HTML is not desirable or possible PreviewRenderers can be used to render source files onto an SWT Composite managed by the renderer itself.
   ```xml
   <extension point="de.sebthom.eclipse.previewer.renderers">
      <previewRenderer class="com.example.ConfigPreviewRenderer" file-extensions="cfg,ini" file-pattern="**/.cfg/_config_rc" file-names="CONFIG_RC" />
   </extension>
   ```

For tree-based formats, extend
[`AbstractTreePreviewRenderer`](plugin/src/main/java/de/sebthom/eclipse/previewer/api/AbstractTreePreviewRenderer.java).
It provides filtering, tree actions, refresh handling, state restoration and source navigation.
Subclasses supply their own parsed model, JFace providers, entry IDs, source ranges and presentation;
see [`JsonPreviewRenderer`](plugin-json/src/main/java/de/sebthom/eclipse/previewer/json/JsonPreviewRenderer.java) for an example.

The Preview Editor requests a tree of [`OutlineEntry`](plugin/src/main/java/de/sebthom/eclipse/previewer/api/OutlineEntry.java)
objects on the render thread.
Give each entry a unique `targetId` that stays stable across refreshes.
The linked Preview view skips outline extraction.

- An `HtmlPreviewRenderer` for text documents overrides `computeOutline(ContentSource)`.
  The editor uses the same text snapshot for HTML and outline generation.
  It requests the outline even when it reuses the last HTML page cached by that editor.
  Each `targetId` must identify an element in the generated HTML.
- A `PreviewRenderer` implements `getOutline()` for the last successful `render(...)` and
  `revealOutlineEntry(String targetId)` to show the selected entry on the SWT thread.

Set a `previewRenderer`'s `name` attribute to its display name in the **Preview as** chooser.
For a general-purpose `previewRenderer`, set `fallback="true"` to try it after specialized contributions in **Automatic** mode.
The default is `false`.
Registry order is preserved within each group.

## <a id="building"></a>Building from Sources

To ensure reproducible builds this Maven project inherits from the [vegardit-maven-parent](https://github.com/vegardit/vegardit-maven-parent)
project which declares fixed versions and sensible default settings for all official Maven plug-ins.

The project also uses the [maven-toolchains-plugin](http://maven.apache.org/plugins/maven-toolchains-plugin/) which decouples the JDK that is
used to execute Maven and it's plug-ins from the target JDK that is used for compilation and/or unit testing. This ensures full binary
compatibility of the compiled artifacts with the runtime library of the required target JDK.

To build the project follow these steps:

1. Download and install a Java 17 SDK, e.g. from:
   - https://adoptium.net/releases.html?variant=openjdk17
   - https://www.azul.com/downloads/?version=java-17-lts&architecture=x86-64-bit&package=jdk

1. Download and install the latest [Maven distribution](https://maven.apache.org/download.cgi).

1. In your user home directory create the file `.m2/toolchains.xml` with the following content:

   ```xml
   <?xml version="1.0" encoding="UTF8"?>
   <toolchains>
      <toolchain>
         <type>jdk</type>
         <provides>
            <version>17</version>
            <vendor>default</vendor>
         </provides>
         <configuration>
            <jdkHome>[PATH_TO_YOUR_JDK_17]</jdkHome>
         </configuration>
      </toolchain>
   </toolchains>
   ```

   Set the `[PATH_TO_YOUR_JDK_17]` parameter accordingly.

1. Checkout the code using one of the following methods:

    - `git clone https://github.com/sebthom/previewer-eclipse-plugin`
    - `svn co https://github.com/sebthom/previewer-eclipse-plugin previewer-eclipse-plugin`

1. Run `mvn clean verify` in the project root directory. This will execute compilation, unit-testing, integration-testing and
   packaging of all artifacts.

Native SWT and browser regression tests are opt-in because they require a graphical session and, for the browser tests,
an installed browser runtime.
On Windows, exclude the Linux and macOS SWT bundles from the test classpath:

```sh
mvn -pl plugin -am verify -Dpreviewer.tests.browser=edge "-Dmaven.test.dependency.excludes=*:org.eclipse.swt.gtk.*,*:org.eclipse.swt.cocoa.*"
```

Replace `edge` with `ie` to test Internet Explorer instead of WebView2.


## <a name="acknowledgement"></a>Acknowledgement

**Draw.io** diagrams are rendered using https://www.draw.io/js/viewer.min.js, which is licensed under [Apache License 2.0 ](https://github.com/jgraph/drawio/blob/dev/LICENSE).

By default, **Graphviz DOT** files are rendered using a bundled version of [Viz.js](https://github.com/mdaines/viz-js), which is licensed under [MIT](https://github.com/mdaines/viz-js/blob/v3/LICENSE).

**JSON** previews use [Jackson Core](https://github.com/FasterXML/jackson-core),
which is licensed under [Apache License 2.0](https://github.com/FasterXML/jackson-core/blob/3.x/LICENSE).

By default, **Markdown** files are rendered using a bundled version of [CommonMark Java](https://github.com/commonmark/commonmark-java), which is licensed under [BSD-2-Clause](https://github.com/commonmark/commonmark-java/blob/main/LICENSE.txt).

Rendered **Markdown** files are styled using [GitHub MarkDown CSS](https://github.com/sindresorhus/github-markdown-css/), which is licensed under [MIT](https://github.com/sindresorhus/github-markdown-css/blob/main/license).

Fenced code blocks in rendered **Markdown** files are highlighted using [Highlight.js](https://highlightjs.org/), which is licensed under the BSD 3-Clause license.

TeX math in rendered **Markdown** files uses a bundled version of [MathJax](https://github.com/mathjax/MathJax), which is licensed under [Apache License 2.0](https://github.com/mathjax/MathJax/blob/master/LICENSE).

**Mermaid** files are rendered using a bundled version of [Mermaid JS](https://github.com/mermaid-js/mermaid), which is licensed under [MIT](https://github.com/mermaid-js/mermaid/blob/develop/LICENSE).

**Pikchr** files and fenced blocks are rendered using bundled versions of [Pikchr](https://pikchr.org/) and [Pikchr.js](https://github.com/abetlen/pikchr-js), which are licensed under the Zero-Clause BSD license.

**PlantUML** files are rendered using a bundled version of [PlantUML](https://github.com/plantuml/plantuml/), which is licensed under [MIT](https://github.com/plantuml/plantuml/blob/master/plantuml-mit/mit-license.txt)


## <a name="license"></a>License

If not otherwise specified (see below), files in this repository fall under the [Eclipse Public License 2.0](LICENSE.txt).

Individual files contain the following tag instead of the full license text:
```
SPDX-License-Identifier: EPL-2.0
```

This enables machine processing of license information based on the SPDX License Identifiers that are available here: https://spdx.org/licenses/.

An exception is made for:
1. files in readable text which contain their own license information, or
2. files in a directory containing a separate `LICENSE.txt` file, or
3. files where an accompanying file exists in the same directory with a `.LICENSE.txt` suffix added to the base-name of the original file.
   For example `foobar.js` is may be accompanied by a `foobar.LICENSE.txt` license file.
