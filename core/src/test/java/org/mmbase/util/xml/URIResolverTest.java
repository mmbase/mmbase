/*

This software is OSI Certified Open Source Software.
OSI Certified is a certification mark of the Open Source Initiative.

The license (Mozilla version 1.0) can be read at the MMBase site.
See http://www.MMBase.org/license

*/
package org.mmbase.util.xml;

import java.io.File;
import java.io.FileWriter;
import java.net.URL;
import javax.xml.transform.Source;
import javax.xml.transform.TransformerException;

import org.junit.*;
import static org.junit.Assert.*;

/**
 * URIResolvers which don't allow remote resources must never fetch from other servers.
 * (example.invalid can't resolve, so these tests don't use the network either way)
 */
public class URIResolverTest {

    private static File dir;

    @BeforeClass
    public static void setup() throws Exception {
        dir = File.createTempFile("uriresolvertest", "");
        dir.delete();
        dir.mkdir();
        FileWriter w = new FileWriter(new File(dir, "local.xsl"));
        w.write("<xsl:stylesheet xmlns:xsl='http://www.w3.org/1999/XSL/Transform' version='1.0' />");
        w.close();
    }

    @AfterClass
    public static void cleanup() {
        new File(dir, "local.xsl").delete();
        dir.delete();
    }

    private URIResolver strict() throws Exception {
        URIResolver.EntryList extra = new URIResolver.EntryList();
        extra.add("ref:", new URL("https://example.invalid/edit/"));
        return new URIResolver(dir.toURI().toURL(), extra, false);
    }

    @Test
    public void local() throws Exception {
        URL u = strict().resolveToURL("local.xsl", null);
        assertNotNull(u);
        assertEquals("file", u.getProtocol());
        assertNotNull(strict().resolve("local.xsl", null));
    }

    @Test
    public void remoteEntryIsSkipped() throws Exception {
        assertNull(strict().resolveToURL("ref:x.xsl", null));
        assertNull(strict().resolveToURL("nonexisting.xsl", null));
    }

    @Test
    public void absoluteRemoteHref() throws Exception {
        assertNull(strict().resolveToURL("https://example.invalid/x.xsl", null));
        try {
            Source s = strict().resolve("https://example.invalid/x.xsl", null);
            fail("Should not have resolved, but got " + s);
        } catch (TransformerException te) {
            assertTrue(te.getMessage(), te.getMessage().contains("not allowed"));
        }
    }

    @Test
    public void relativeHrefRemoteBase() throws Exception {
        try {
            Source s = strict().resolve("x.xsl", "https://example.invalid/edit/a.xsl");
            fail("Should not have resolved, but got " + s);
        } catch (TransformerException te) {
            assertTrue(te.getMessage(), te.getMessage().contains("not allowed"));
        }
    }

    /**
     * Resources in the database have URL's like http://localhost/node/..., which must still be usable.
     */
    @Test
    public void nodeURLsAreLocal() throws Exception {
        URL node = org.mmbase.util.ResourceLoaderTestAccess.nodeURL("xslt/");
        URIResolver.EntryList extra = new URIResolver.EntryList();
        extra.add("db:", node);
        URIResolver r = new URIResolver(dir.toURI().toURL(), extra, false);
        URL u = r.resolveToURL("db:a.xsl", null);
        assertNotNull("node URL should not be refused", u);
        assertEquals("http://localhost/node/xslt/a.xsl", u.toString());
    }

    @Test
    public void equalsDependsOnAllowRemote() throws Exception {
        URL cwd = dir.toURI().toURL();
        assertEquals(new URIResolver(cwd, null, false), new URIResolver(cwd, null, false));
        assertFalse(new URIResolver(cwd, null, false).equals(new URIResolver(cwd, null, true)));
    }
}
