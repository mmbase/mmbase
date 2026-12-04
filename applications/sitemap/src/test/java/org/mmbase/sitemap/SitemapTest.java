/*

This software is OSI Certified Open Source Software.
OSI Certified is a certification mark of the Open Source Initiative.

The license (Mozilla version 1.0) can be read at the MMBase site.
See http://www.MMBase.org/license

*/
package org.mmbase.sitemap;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;
import java.util.function.Consumer;

import javax.xml.parsers.DocumentBuilderFactory;

import org.w3c.dom.Document;

import static org.junit.Assert.*;
import org.junit.*;
import org.junit.rules.TemporaryFolder;

/**
 * @author Michiel Meeuwissen
 */
public class SitemapTest {

    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    public static class TestEntries implements SitemapEntries {
        Map<String, String> params;
        @Override
        public void init(Map<String, String> params) {
            this.params = params;
        }
        @Override
        public void generate(SitemapContext context, Consumer<SitemapEntry> out) {
        }
    }

    private static Document parse(String xml) throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        return factory.newDocumentBuilder().parse(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)));
    }

    private static Document parse(File file) throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        return factory.newDocumentBuilder().parse(file);
    }

    private static int urls(File file) throws Exception {
        return parse(file).getElementsByTagNameNS(SitemapWriter.NS, "url").getLength();
    }

    @Test
    public void config() throws Exception {
        SitemapConfig config = new SitemapConfig(parse(
            "<sitemap baseurl='https://www.example.org/' ttl='60' languages='nl, en' maxbytes='2048'>" +
            "  <url changefreq='daily' priority='1.0'>/</url>" +
            "  <nodes type='pages'>" +
            "    <param name='n' node='true' />" +
            "  </nodes>" +
            "  <break />" +
            "  <nodes type='mediafragments' lastmodified='lastmodified' changefreq='monthly'>" +
            "    <constraint field='show' value='true' />" +
            "    <frameworkparam name='component'>oip</frameworkparam>" +
            "    <frameworkparam name='block'>mediafragment</frameworkparam>" +
            "    <frameworkparam name='media' node='true' />" +
            "  </nodes>" +
            "  <entries class='" + TestEntries.class.getName() + "'>" +
            "    <param name='foo'>bar</param>" +
            "  </entries>" +
            "</sitemap>"));
        assertEquals("https://www.example.org", config.baseUrl);
        assertEquals(60000, config.ttl);
        assertEquals(SitemapConfig.MAX_URLS, config.maxUrls);
        assertEquals(2048, config.maxBytes);
        assertEquals(Arrays.asList(new Locale("nl"), new Locale("en")), config.languages);
        assertEquals("userlocale", config.localeParameter);
        assertNull(config.directory);
        assertEquals(5, config.sources.size());

        assertEquals("/", ((SitemapConfig.UrlEntries) config.sources.get(0)).path);
        NodesEntries pages = (NodesEntries) config.sources.get(1);
        assertEquals("pages", pages.type);
        assertTrue(pages.params.get(0).node);
        assertSame(SitemapConfig.BREAK, config.sources.get(2));
        NodesEntries media = (NodesEntries) config.sources.get(3);
        assertEquals("mediafragments", media.type);
        assertEquals("", media.page);
        assertEquals("lastmodified", media.lastModified);
        assertEquals("EQUAL", media.constraints.get(0).operator);
        assertEquals("true", media.constraints.get(0).value);
        assertEquals(3, media.frameworkParams.size());
        assertFalse(media.frameworkParams.get(1).node);
        assertEquals("mediafragment", media.frameworkParams.get(1).value);
        assertTrue(media.frameworkParams.get(2).node);
        assertEquals(Collections.singletonMap("foo", "bar"), ((TestEntries) config.sources.get(4)).params);
    }

    @Test
    public void defaults() throws Exception {
        SitemapConfig config = new SitemapConfig(parse("<sitemap maxurls='100000' maxbytes='999999999' />"));
        assertNull(config.baseUrl);
        assertEquals(6 * 3600 * 1000, config.ttl);
        assertEquals(SitemapConfig.MAX_URLS, config.maxUrls);
        assertEquals(SitemapConfig.MAX_BYTES, config.maxBytes);
        assertTrue(config.languages.isEmpty());
        assertTrue(config.sources.isEmpty());
    }

    @Test
    public void notANumber() throws Exception {
        try {
            new SitemapConfig(parse("<sitemap ttl='6h' />"));
            fail();
        } catch (IllegalArgumentException iae) {
            assertEquals("Attribute 'ttl' of <sitemap> is not a number: '6h'", iae.getMessage());
        }
    }

    @Test(expected = IllegalArgumentException.class)
    public void unknownElement() throws Exception {
        new SitemapConfig(parse("<sitemap><foo /></sitemap>"));
    }

    @Test(expected = IllegalArgumentException.class)
    public void wrongClass() throws Exception {
        new SitemapConfig(parse("<sitemap><entries class='java.lang.String' /></sitemap>"));
    }

    @Test
    public void single() throws Exception {
        File dir = folder.newFolder();
        Map<String, String> alternates = new LinkedHashMap<>();
        alternates.put("nl", "https://e.org/media/1/a.nl");
        alternates.put("x-default", "https://e.org/media/1/a");
        SitemapWriter.Result result;
        try (SitemapWriter writer = new SitemapWriter(dir, 50000, SitemapConfig.MAX_BYTES, 5000)) {
            writer.write(new SitemapEntry("https://e.org/?a=1&b=2", null, "daily", "1.0", null));
            writer.write(new SitemapEntry("https://e.org/media/1/a", new Date(1000), null, null, alternates));
            result = writer.finish("https://e.org/sitemap.xml");
        }
        assertEquals(1, result.files.size());
        assertEquals(2, result.getCount());
        assertNull(result.get(1));
        assertFalse(new File(dir, SitemapWriter.INDEX).exists());
        File file = result.get(0);
        assertEquals(1000, file.lastModified());
        Document doc = parse(file);
        assertEquals("urlset", doc.getDocumentElement().getLocalName());
        assertEquals(SitemapWriter.NS, doc.getDocumentElement().getNamespaceURI());
        assertEquals(2, doc.getElementsByTagNameNS(SitemapWriter.NS, "url").getLength());
        assertEquals("https://e.org/?a=1&b=2", doc.getElementsByTagNameNS(SitemapWriter.NS, "loc").item(0).getTextContent());
        assertEquals("1970-01-01T00:00:01Z", doc.getElementsByTagNameNS(SitemapWriter.NS, "lastmod").item(0).getTextContent());
        assertEquals(2, doc.getElementsByTagNameNS(SitemapWriter.XHTML_NS, "link").getLength());
    }

    @Test
    public void empty() throws Exception {
        File dir = folder.newFolder();
        SitemapWriter.Result result;
        try (SitemapWriter writer = new SitemapWriter(dir, 50000, SitemapConfig.MAX_BYTES, 5000)) {
            writer.newFile();
            result = writer.finish("https://e.org/sitemap.xml");
        }
        assertEquals(1, result.files.size());
        assertEquals(0, urls(result.get(0)));
        assertEquals(5000, result.get(0).lastModified());
    }

    @Test
    public void splitOnCountAndBreak() throws Exception {
        File dir = folder.newFolder();
        SitemapWriter.Result result;
        try (SitemapWriter writer = new SitemapWriter(dir, 10, SitemapConfig.MAX_BYTES, 5000)) {
            for (int i = 0; i < 25; i++) {
                writer.write(new SitemapEntry("https://e.org/" + i, new Date(i * 1000L), null, null, null));
            }
            writer.newFile();
            writer.newFile();
            writer.write(new SitemapEntry("https://e.org/after-break"));
            result = writer.finish("https://e.org/sitemap.xml");
        }
        assertEquals(4, result.files.size());
        assertEquals(26, result.getCount());
        assertEquals(Arrays.asList(10, 10, 5, 1), Arrays.asList(urls(result.get(1)), urls(result.get(2)), urls(result.get(3)), urls(result.get(4))));
        // every file has the newest lastmod of its entries, or the generation time if none
        assertEquals(9000, result.get(1).lastModified());
        assertEquals(24000, result.get(3).lastModified());
        assertEquals(5000, result.get(4).lastModified());
        Document index = parse(result.get(0));
        assertEquals("sitemapindex", index.getDocumentElement().getLocalName());
        assertEquals("https://e.org/sitemap.xml?page=3", index.getElementsByTagNameNS(SitemapWriter.NS, "loc").item(2).getTextContent());
        assertEquals("1970-01-01T00:00:24Z", index.getElementsByTagNameNS(SitemapWriter.NS, "lastmod").item(2).getTextContent());
        assertEquals(24000, result.get(0).lastModified());
        assertEquals(24000, result.lastModified(0));
        assertEquals(9000, result.lastModified(1));
        assertEquals(5000, result.lastModified(4));
        assertEquals(-1, result.lastModified(5));
        assertNull(result.get(5));
        assertNull(result.get(-1));
    }

    @Test
    public void splitOnSize() throws Exception {
        File dir = folder.newFolder();
        SitemapWriter.Result result;
        try (SitemapWriter writer = new SitemapWriter(dir, 50000, 2048, 5000)) {
            for (int i = 0; i < 100; i++) {
                writer.write(new SitemapEntry("https://e.org/a/rather/long/url/to/fill/the/file/" + i));
            }
            result = writer.finish("https://e.org/sitemap.xml");
        }
        assertTrue(result.files.size() > 1);
        assertEquals(100, result.getCount());
        for (int i = 1; i <= result.files.size(); i++) {
            assertTrue(result.get(i).length() <= 2048);
            assertTrue(urls(result.get(i)) > 0);
        }
    }

    @Test
    public void read() throws Exception {
        File dir = folder.newFolder();
        try (SitemapWriter writer = new SitemapWriter(dir, 2, SitemapConfig.MAX_BYTES, 5000)) {
            for (int i = 0; i < 3; i++) {
                writer.write(new SitemapEntry("https://e.org/" + i, new Date((i + 1) * 1000L), null, null, null));
            }
            writer.finish("https://e.org/sitemap.xml");
        }
        SitemapWriter.Result read = SitemapWriter.Result.read(dir);
        assertNotNull(read);
        assertEquals(5000, read.generated);
        assertEquals(2, read.files.size());
        assertEquals(3, read.getCount());
        assertEquals(3000, read.files.get(1).lastModified);
        assertEquals(3000, read.lastModified(0));
        assertEquals(new File(dir, SitemapWriter.INDEX), read.get(0));
        assertNull(SitemapWriter.Result.read(folder.newFolder()));
        assertNull(read.configuration);
    }

    @Test
    public void readConfiguration() throws Exception {
        File dir = folder.newFolder();
        try (SitemapWriter writer = new SitemapWriter(dir, 50000, SitemapConfig.MAX_BYTES, 5000)) {
            writer.setConfiguration("abc123");
            writer.write(new SitemapEntry("https://e.org/", null, null, null, null));
            writer.finish("https://e.org/sitemap.xml");
        }
        assertEquals("abc123", SitemapWriter.Result.read(dir).configuration);
    }

    @Test
    public void absolute() {
        assertEquals("https://e.org/media/1/Caf%C3%A9", SitemapContext.absolute("https://e.org", "/media/1/Caf\u00e9"));
        assertEquals("https://e.org/a%20b", SitemapContext.absolute("https://e.org", "a b"));
        assertEquals("http://other.org/x", SitemapContext.absolute("https://e.org", "http://other.org/x"));
    }

    @Test
    public void robotsConfig() throws Exception {
        SitemapConfig config = new SitemapConfig(parse(
            "<sitemap path='map.xml'>" +
            "  <url>/</url>" +
            "  <robots>" +
            "    <text>\n" +
            "      User-agent: GPTBot\n" +
            "      Disallow: /\n" +
            "\n" +
            "      User-agent: *\n" +
            "      Crawl-delay: 10\n" +
            "    </text>" +
            "    <disallow>" +
            "      <url>/secret</url>" +
            "      <nodes type='pages'><param name='n' node='true' /></nodes>" +
            "    </disallow>" +
            "  </robots>" +
            "</sitemap>"));
        assertEquals("/map.xml", config.path);
        assertEquals(1, config.sources.size());
        assertEquals("User-agent: GPTBot\nDisallow: /\n\nUser-agent: *\nCrawl-delay: 10", config.robotsText);
        assertTrue(config.robotsSitemap);
        assertEquals(2, config.robotsDisallow.size());

        SitemapConfig none = new SitemapConfig(parse("<sitemap />"));
        assertNull(none.robotsText);
        assertTrue(none.robotsSitemap);
        assertTrue(none.robotsDisallow.isEmpty());
        assertEquals("/sitemap.xml", none.path);
        assertFalse(new SitemapConfig(parse("<sitemap><robots sitemap='false' /></sitemap>")).robotsSitemap);
    }

    @Test(expected = IllegalArgumentException.class)
    public void nestedRobots() throws Exception {
        new SitemapConfig(parse("<sitemap><robots><disallow><robots /></disallow></robots></sitemap>"));
    }

    @Test
    public void robots() {
        assertEquals("Sitemap: https://e.org/sitemap.xml\n",
                     SitemapGenerator.robots(null, Collections.<String>emptyList(), "https://e.org/sitemap.xml"));
        assertEquals("User-agent: *\nCrawl-delay: 10\n\nUser-agent: *\nDisallow: /a$\nDisallow: /b.nl$\n\nSitemap: https://e.org/sitemap.xml\n",
                     SitemapGenerator.robots("User-agent: *\nCrawl-delay: 10", Arrays.asList("/a", "/b.nl"), "https://e.org/sitemap.xml"));
        assertEquals("", SitemapGenerator.robots(null, Collections.<String>emptyList(), null));
        assertEquals("/media/1/a%2Ab%24?x=1", SitemapGenerator.path("https://e.org", "https://e.org/media/1/a*b$?x=1"));
        assertNull(SitemapGenerator.path("https://e.org", "https://other.org/media/1"));
        assertNull(SitemapGenerator.path("https://e.org", "https://e.org.evil/x"));
    }

    @Test
    public void entry() {
        SitemapEntry e = new SitemapEntry("https://e.org/", new Date(0), null, null, new HashMap<>());
        assertNull(e.getLastModified());
        assertTrue(e.getAlternates().isEmpty());
    }
}
