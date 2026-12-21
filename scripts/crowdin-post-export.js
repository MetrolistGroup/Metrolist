// Deploy the output of scripts/generate_crowdin_processor.py.
function millionForm(name, other) {
    // Generated plural rules
    return other.replace('quantity="other"', 'quantity="many"');
}

// Metrolist Compose resources. Leave other Crowdin files unchanged.
if (/(^|\/)strings\.xml$/.test(fileName)) {
    // Drop source-only translator hints, including those for skipped strings.
    content = content.replace(/^[ \t]*<!-- Translators:[\s\S]*?-->[ \t]*\r?\n/gm, "");
    if (content.indexOf("docs/translation-attribution.md") < 0 && /<(string|plurals)\s/.test(content)) {
        const credits = "<!-- Imported from the official Metrolist Android translations. --><!-- Source revision: 6ee482cbe3a076092436a3cb1b53571ffead3097 --><!-- See docs/translation-attribution.md for credits and licensing. -->";
        content = content.replace(/<resources\b/, credits + "<resources");
    }
    // Compose reads quotes and percent signs literally. Keep %%1$d intact.
    content = content.replace(/(<(?:string|item)\b[^>]*>)([\s\S]*?)(<\/(?:string|item)>)/g,
        function (_, open, value, close) {
            return open + value.replace(/\\u0027/g, "'").replace(/\\u0022/g, '"')
                .replace(/\\+(['"]|%(?=\d+\$[ds]))/g, "$1")
                .replace(/^\\([@?])/, "$1").replace(/%%(?!\d+\$[ds])/g, "%") + close;
        });
    // Android omits the CLDR million form in these languages.
    if (/^(ca|es|fr|it|pt|lld|scn|vec)(-|$)/.test(languageId)) {
        content = content.replace(/<plurals\b[^>]*\bname="([^"]+)"[^>]*>[\s\S]*?<\/plurals>/g, function (block, name) {
            if (block.indexOf('quantity="many"') >= 0) return block;
            return block.replace(/([ \t]*)(<item quantity="other">[\s\S]*?<\/item>)/,
                function (line, indent, other) { return indent + millionForm(name, other) + "\n" + line; });
        });
    }
}
