package com.cosmerearchives.audiobookresearcher;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** Extracts reading-order plain text and chapter starts from a DRM-free EPUB. */
final class EpubText {
    final String title;
    final String text;
    final List<ReadAlongText.Chapter> chapters;

    private EpubText(String title, String text, List<ReadAlongText.Chapter> chapters) {
        this.title = title; this.text = text; this.chapters = chapters;
    }

    private static final Pattern ATTR = Pattern.compile("([\\w:-]+)\\s*=\\s*(\"([^\"]*)\"|'([^']*)')");

    static EpubText read(File epub) throws IOException {
        try (ZipFile zip = new ZipFile(epub)) {
            String container = entry(zip, "META-INF/container.xml");
            if (container == null) throw new IOException("Not an EPUB (no META-INF/container.xml)");
            if (zip.getEntry("META-INF/encryption.xml") != null) {
                String enc = entry(zip, "META-INF/encryption.xml");
                if (enc != null && enc.contains("EncryptedData") && !enc.contains("font"))
                    throw new IOException("This EPUB is DRM-protected and can't be read");
            }
            Matcher root = Pattern.compile("full-path\\s*=\\s*[\"']([^\"']+)[\"']").matcher(container);
            if (!root.find()) throw new IOException("EPUB has no package document");
            String opfPath = root.group(1);
            String opf = entry(zip, opfPath);
            if (opf == null) throw new IOException("EPUB package document is missing");
            String base = opfPath.contains("/") ? opfPath.substring(0, opfPath.lastIndexOf('/') + 1) : "";

            String bookTitle = "";
            Matcher tm = Pattern.compile("<dc:title[^>]*>([\\s\\S]*?)</dc:title>").matcher(opf);
            if (tm.find()) bookTitle = decodeEntities(tm.group(1).replaceAll("<[^>]+>", "")).trim();

            Map<String, String[]> manifest = new HashMap<>(); // id -> {path, mediaType, properties}
            Matcher items = Pattern.compile("<(?:opf:)?item\\b[^>]*>").matcher(opf);
            while (items.find()) {
                Map<String, String> a = attrs(items.group());
                String id = a.get("id"), href = a.get("href");
                if (id == null || href == null) continue;
                manifest.put(id, new String[]{resolve(base, href), a.getOrDefault("media-type", ""),
                    a.getOrDefault("properties", "")});
            }

            List<String> spine = new ArrayList<>();
            Matcher refs = Pattern.compile("<(?:opf:)?itemref\\b[^>]*>").matcher(opf);
            while (refs.find()) {
                Map<String, String> a = attrs(refs.group());
                String[] item = manifest.get(a.get("idref"));
                if (item == null || "no".equals(a.get("linear"))) continue;
                if (!spine.contains(item[0])) spine.add(item[0]);
            }
            if (spine.isEmpty()) throw new IOException("EPUB has no readable chapters");

            StringBuilder all = new StringBuilder();
            Map<String, Integer> fileStart = new HashMap<>();
            Map<String, Integer> anchorStart = new HashMap<>();
            List<ReadAlongText.Chapter> fallback = new ArrayList<>();
            for (String path : spine) {
                String html = entry(zip, path);
                if (html == null) continue;
                int start = all.length();
                fileStart.put(path, start);
                Map<String, Integer> ids = new HashMap<>();
                String body = htmlToText(html, ids);
                if (body.isEmpty()) continue;
                all.append(body).append("\n\n");
                for (Map.Entry<String, Integer> e : ids.entrySet())
                    anchorStart.put(path + "#" + e.getKey(), start + e.getValue());
                String heading = firstHeading(html);
                fallback.add(new ReadAlongText.Chapter(heading.isEmpty() ? "Section " + (fallback.size() + 1) : heading, start));
            }
            String text = all.toString().trim();

            List<ReadAlongText.Chapter> toc = readToc(zip, manifest, opf, fileStart, anchorStart);
            List<ReadAlongText.Chapter> chapters = toc.size() >= 2 ? toc : fallback;
            if (chapters.isEmpty() || chapters.get(0).start > 0)
                chapters.add(0, new ReadAlongText.Chapter(bookTitle.isEmpty() ? "Beginning" : bookTitle, 0));
            return new EpubText(bookTitle, text, chapters);
        }
    }

    private static List<ReadAlongText.Chapter> readToc(ZipFile zip, Map<String, String[]> manifest, String opf,
                                                      Map<String, Integer> fileStart, Map<String, Integer> anchorStart) throws IOException {
        LinkedHashMap<String, String> entries = new LinkedHashMap<>(); // resolved href -> title
        for (String[] item : manifest.values()) {
            if (!item[2].contains("nav")) continue;
            String nav = entry(zip, item[0]);
            if (nav == null) continue;
            String navBase = dir(item[0]);
            Matcher tocNav = Pattern.compile("<nav\\b[^>]*type\\s*=\\s*[\"']toc[\"'][^>]*>([\\s\\S]*?)</nav>").matcher(nav);
            String block = tocNav.find() ? tocNav.group(1) : nav;
            Matcher a = Pattern.compile("<a\\b([^>]*)>([\\s\\S]*?)</a>").matcher(block);
            while (a.find()) {
                String href = attrs(a.group(1)).get("href");
                String label = decodeEntities(a.group(2).replaceAll("<[^>]+>", " ")).replaceAll("\\s+", " ").trim();
                if (href != null && !label.isEmpty()) entries.putIfAbsent(resolve(navBase, href), label);
            }
        }
        if (entries.isEmpty()) {
            Matcher spineTag = Pattern.compile("<(?:opf:)?spine\\b[^>]*>").matcher(opf);
            String ncxId = spineTag.find() ? attrs(spineTag.group()).get("toc") : null;
            String[] ncxItem = ncxId == null ? null : manifest.get(ncxId);
            if (ncxItem == null) {
                for (String[] item : manifest.values()) if (item[1].contains("ncx")) ncxItem = item;
            }
            String ncx = ncxItem == null ? null : entry(zip, ncxItem[0]);
            if (ncx != null) {
                String ncxBase = dir(ncxItem[0]);
                Matcher p = Pattern.compile("<navLabel>\\s*<text>([\\s\\S]*?)</text>\\s*</navLabel>\\s*<content\\b([^>]*)/?>").matcher(ncx);
                while (p.find()) {
                    String src = attrs(p.group(2)).get("src");
                    String label = decodeEntities(p.group(1)).replaceAll("\\s+", " ").trim();
                    if (src != null && !label.isEmpty()) entries.putIfAbsent(resolve(ncxBase, src), label);
                }
            }
        }
        List<ReadAlongText.Chapter> out = new ArrayList<>();
        int last = -1;
        for (Map.Entry<String, String> e : entries.entrySet()) {
            String href = e.getKey();
            Integer at = anchorStart.get(href);
            if (at == null) at = fileStart.get(href.contains("#") ? href.substring(0, href.indexOf('#')) : href);
            if (at == null || at <= last) continue; // out of reading order or not in spine
            out.add(new ReadAlongText.Chapter(e.getValue(), at));
            last = at;
        }
        return out;
    }

    private static String firstHeading(String html) {
        Matcher h = Pattern.compile("<h[1-3]\\b[^>]*>([\\s\\S]*?)</h[1-3]>", Pattern.CASE_INSENSITIVE).matcher(html);
        if (!h.find()) return "";
        String t = decodeEntities(h.group(1).replaceAll("<[^>]+>", " ")).replaceAll("\\s+", " ").trim();
        return t.length() > 80 ? t.substring(0, 80) + "…" : t;
    }

    // Avoid Set.of/Map.of: they need Android 11, and Codex supports Android 8.
    private static final java.util.Set<String> BLOCKS = new java.util.HashSet<>(java.util.Arrays.asList(
        "p", "div", "h1", "h2", "h3", "h4", "h5", "h6", "li", "tr", "blockquote", "section",
        "article", "header", "footer", "aside", "hr", "pre", "table", "ul", "ol", "dd", "dt", "figure"));

    /** Strips markup to readable text, recording where each id="..." lands in the output. */
    static String htmlToText(String html, Map<String, Integer> ids) {
        StringBuilder out = new StringBuilder();
        int bodyAt = indexOfIgnoreCase(html, "<body", 0);
        int i = bodyAt >= 0 ? bodyAt : 0, n = html.length();
        boolean pendingSpace = false;
        while (i < n) {
            char c = html.charAt(i);
            if (c == '<') {
                if (html.startsWith("<!--", i)) {
                    int end = html.indexOf("-->", i + 4);
                    i = end < 0 ? n : end + 3;
                    continue;
                }
                int end = html.indexOf('>', i);
                if (end < 0) break;
                String tag = html.substring(i + 1, end);
                String name = tagName(tag);
                if (name.equals("script") || name.equals("style") || name.equals("head")) {
                    int close = indexOfIgnoreCase(html, "</" + name, end);
                    i = close < 0 ? n : html.indexOf('>', close) + 1;
                    if (i <= 0) i = n;
                    continue;
                }
                if (ids != null) {
                    String id = attrs(tag).get("id");
                    if (id != null) ids.putIfAbsent(id, out.length() + (pendingSpace && out.length() > 0 ? 1 : 0));
                }
                if (name.equals("br")) { trimTrailingSpaces(out); out.append('\n'); pendingSpace = false; }
                else if (BLOCKS.contains(name)) { paragraphBreak(out); pendingSpace = false; }
                i = end + 1;
                continue;
            }
            String piece;
            if (c == '&') {
                int semi = html.indexOf(';', i);
                if (semi > i && semi - i <= 10) { piece = decodeEntities(html.substring(i, semi + 1)); i = semi + 1; }
                else { piece = "&"; i++; }
            } else { piece = String.valueOf(c); i++; }
            for (int k = 0; k < piece.length(); k++) {
                char p = piece.charAt(k);
                if (Character.isWhitespace(p) || p == '\u00a0') { pendingSpace = true; continue; }
                if (pendingSpace && out.length() > 0 && out.charAt(out.length() - 1) != '\n') out.append(' ');
                pendingSpace = false;
                out.append(p);
            }
        }
        return out.toString().trim();
    }

    private static void paragraphBreak(StringBuilder out) {
        trimTrailingSpaces(out);
        if (out.length() == 0) return;
        if (out.charAt(out.length() - 1) != '\n') out.append('\n');
        if (out.length() < 2 || out.charAt(out.length() - 2) != '\n') out.append('\n');
    }

    private static void trimTrailingSpaces(StringBuilder out) {
        while (out.length() > 0 && out.charAt(out.length() - 1) == ' ') out.setLength(out.length() - 1);
    }

    private static String tagName(String tag) {
        int s = tag.startsWith("/") ? 1 : 0, e = s;
        while (e < tag.length() && (Character.isLetterOrDigit(tag.charAt(e)) || tag.charAt(e) == ':')) e++;
        String name = tag.substring(s, e).toLowerCase(java.util.Locale.ROOT);
        int colon = name.indexOf(':');
        return colon >= 0 ? name.substring(colon + 1) : name;
    }

    private static int indexOfIgnoreCase(String s, String needle, int from) {
        for (int i = Math.max(0, from); i + needle.length() <= s.length(); i++)
            if (s.regionMatches(true, i, needle, 0, needle.length())) return i;
        return -1;
    }

    static Map<String, String> attrs(String tag) {
        Map<String, String> out = new HashMap<>();
        Matcher m = ATTR.matcher(tag);
        while (m.find()) {
            String key = m.group(1);
            int colon = key.indexOf(':');
            if (colon >= 0 && !key.startsWith("xml")) key = key.substring(colon + 1);
            out.put(key, decodeEntities(m.group(3) != null ? m.group(3) : m.group(4)));
        }
        return out;
    }

    private static final Map<String, String> NAMED = new HashMap<>();
    static {
        String[] named = {
            "amp", "&",
            "lt", "<",
            "gt", ">",
            "quot", "\"",
            "apos", "'",
            "nbsp", " ",
            "mdash", "—",
            "ndash", "–",
            "rsquo", "’",
            "lsquo", "‘",
            "rdquo", "”",
            "ldquo", "“",
            "hellip", "…",
            "shy", "",
            "copy", "©",
            "eacute", "é",
            "thinsp", " ",
            "ensp", " ",
            "emsp", " ",
            "zwnj", "",
        };
        for (int i = 0; i < named.length; i += 2) NAMED.put(named[i], named[i + 1]);
    }

    static String decodeEntities(String s) {
        if (s.indexOf('&') < 0) return s;
        Matcher m = Pattern.compile("&(#x[0-9a-fA-F]+|#[0-9]+|[a-zA-Z]+);").matcher(s);
        StringBuilder b = new StringBuilder();
        while (m.find()) {
            String e = m.group(1), r;
            try {
                if (e.startsWith("#x")) r = new String(Character.toChars(Integer.parseInt(e.substring(2), 16)));
                else if (e.startsWith("#")) r = new String(Character.toChars(Integer.parseInt(e.substring(1))));
                else r = NAMED.getOrDefault(e, m.group());
            } catch (RuntimeException bad) { r = m.group(); }
            m.appendReplacement(b, Matcher.quoteReplacement(r));
        }
        m.appendTail(b);
        return b.toString();
    }

    private static String dir(String path) {
        return path.contains("/") ? path.substring(0, path.lastIndexOf('/') + 1) : "";
    }

    /** Resolves an href against a directory inside the zip, keeping any #fragment. */
    static String resolve(String base, String href) {
        String frag = "";
        int hash = href.indexOf('#');
        if (hash >= 0) { frag = href.substring(hash); href = href.substring(0, hash); }
        try { href = URLDecoder.decode(href.replace("+", "%2B"), "UTF-8"); } catch (Exception ignored) {}
        if (href.isEmpty()) return frag;
        String joined = href.startsWith("/") ? href.substring(1) : base + href;
        ArrayList<String> parts = new ArrayList<>();
        for (String p : joined.split("/")) {
            if (p.isEmpty() || p.equals(".")) continue;
            if (p.equals("..")) { if (!parts.isEmpty()) parts.remove(parts.size() - 1); }
            else parts.add(p);
        }
        return String.join("/", parts) + frag;
    }

    private static String entry(ZipFile zip, String path) throws IOException {
        ZipEntry e = zip.getEntry(path);
        if (e == null) {
            // Some EPUBs differ in case or URL-encoding between manifest and zip.
            java.util.Enumeration<? extends ZipEntry> all = zip.entries();
            while (all.hasMoreElements()) {
                ZipEntry c = all.nextElement();
                if (c.getName().equalsIgnoreCase(path)) { e = c; break; }
            }
        }
        if (e == null) return null;
        try (InputStream in = zip.getInputStream(e)) {
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            byte[] chunk = new byte[16384];
            int r;
            while ((r = in.read(chunk)) > 0) buf.write(chunk, 0, r);
            return buf.toString(StandardCharsets.UTF_8.name());
        }
    }
}
