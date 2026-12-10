package com.cosmerearchives.audiobookresearcher;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.Test;

public class EpubTextTest {
    private static void put(ZipOutputStream z, String name, String body) throws Exception {
        z.putNextEntry(new ZipEntry(name));
        z.write(body.getBytes(StandardCharsets.UTF_8));
        z.closeEntry();
    }

    @Test public void readsSpineTextAndTocChapters() throws Exception {
        File f = File.createTempFile("book", ".epub");
        try (ZipOutputStream z = new ZipOutputStream(new FileOutputStream(f))) {
            put(z, "mimetype", "application/epub+zip");
            put(z, "META-INF/container.xml", "<container><rootfiles><rootfile full-path=\"OEBPS/content.opf\"/></rootfiles></container>");
            put(z, "OEBPS/content.opf", "<package><metadata><dc:title>Test Book</dc:title></metadata><manifest>"
                + "<item id=\"nav\" href=\"nav.xhtml\" media-type=\"application/xhtml+xml\" properties=\"nav\"/>"
                + "<item href=\"Text/ch1.xhtml\" id=\"c1\" media-type=\"application/xhtml+xml\"/>"
                + "<item id=\"c2\" href=\"Text/ch%202.xhtml\" media-type=\"application/xhtml+xml\"/>"
                + "<item id=\"cover\" href=\"Text/cover.xhtml\" media-type=\"application/xhtml+xml\"/>"
                + "</manifest><spine><itemref idref=\"cover\" linear=\"no\"/><itemref idref=\"c1\"/><itemref idref=\"c2\"/></spine></package>");
            put(z, "OEBPS/nav.xhtml", "<html><body><nav epub:type=\"toc\"><ol>"
                + "<li><a href=\"Text/ch1.xhtml\">Prelude</a></li>"
                + "<li><a href=\"Text/ch1.xhtml#p2\">Chapter 1</a></li>"
                + "<li><a href=\"Text/ch%202.xhtml\">Chapter 2</a></li></ol></nav></body></html>");
            put(z, "OEBPS/Text/ch1.xhtml", "<html><head><title>x</title><style>p{}</style></head><body><h1>Prelude</h1>"
                + "<p>Kalak rounded a ridge&#8212;and stopped.</p><p id=\"p2\">&ldquo;Kill me,&rdquo; he said. Don&rsquo;t&nbsp;go.</p></body></html>");
            put(z, "OEBPS/Text/ch 2.xhtml", "<html><body><h2>Two</h2><p>Second <i>chapter</i> text.<br/>Line two.</p></body></html>");
            put(z, "OEBPS/Text/cover.xhtml", "<html><body><p>COVER</p></body></html>");
        }
        EpubText book = EpubText.read(f);
        f.delete();
        assertEquals("Test Book", book.title);
        assertTrue(book.text.startsWith("Prelude\n\nKalak rounded a ridge—and stopped."));
        assertTrue(!book.text.contains("COVER"));
        assertEquals(3, book.chapters.size());
        assertTrue(book.text.startsWith("“Kill me,”", book.chapters.get(1).start));
        assertTrue(book.text.startsWith("Two", book.chapters.get(2).start));
        ReadAlongText text = new ReadAlongText(book.text, book.chapters);
        assertEquals(1, text.chapterIndexAt(text.charAtWord(text.wordAtChar(book.text.indexOf("Don")))));
        assertTrue(java.util.Arrays.asList(text.words).contains("dont"));
    }
}
