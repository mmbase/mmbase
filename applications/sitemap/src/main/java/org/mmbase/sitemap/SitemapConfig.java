/*

This software is OSI Certified Open Source Software.
OSI Certified is a certification mark of the Open Source Initiative.

The license (Mozilla version 1.0) can be read at the MMBase site.
See http://www.MMBase.org/license

*/
package org.mmbase.sitemap;

import java.util.*;
import java.util.function.Consumer;

import org.w3c.dom.*;

/**
 * The configuration of the sitemap, normally read from <code>config/utils/sitemap.xml</code>. E.g.:
 * <pre>
 * &lt;sitemap baseurl="https://www.example.org" ttl="21600" languages="nl,en"&gt;
 *   &lt;url changefreq="daily" priority="1.0"&gt;/&lt;/url&gt;
 *
 *   &lt;!-- mmsite pages: SiteUrlConverter takes the node as the block parameter 'n' --&gt;
 *   &lt;nodes type="pages"&gt;
 *     &lt;frameworkparam name="component"&gt;mmsite&lt;/frameworkparam&gt;
 *     &lt;frameworkparam name="block"&gt;page&lt;/frameworkparam&gt;
 *     &lt;param name="n" node="true" /&gt;
 *   &lt;/nodes&gt;
 *
 *   &lt;break /&gt;
 *
 *   &lt;!-- nodes with a url converter that takes the node as a framework parameter --&gt;
 *   &lt;nodes type="mediafragments" lastmodified="lastmodified" changefreq="monthly"&gt;
 *     &lt;constraint field="show" value="true" /&gt;
 *     &lt;frameworkparam name="component"&gt;oip&lt;/frameworkparam&gt;
 *     &lt;frameworkparam name="block"&gt;mediafragment&lt;/frameworkparam&gt;
 *     &lt;frameworkparam name="media" node="true" /&gt;
 *   &lt;/nodes&gt;
 *
 *   &lt;!-- anything else --&gt;
 *   &lt;entries class="com.example.MyEntries"&gt;
 *     &lt;param name="foo"&gt;bar&lt;/param&gt;
 *   &lt;/entries&gt;
 *
 *   &lt;robots&gt;
 *     &lt;text&gt;
 *       User-agent: GPTBot
 *       Disallow: /
 *
 *       User-agent: *
 *       Crawl-delay: 10
 *       Disallow: /editors/
 *     &lt;/text&gt;
 *     &lt;disallow&gt;
 *       &lt;nodes type="pages"&gt;
 *         &lt;constraint field="hidden" value="true" /&gt;
 *         &lt;frameworkparam name="component"&gt;mmsite&lt;/frameworkparam&gt;
 *         &lt;frameworkparam name="block"&gt;page&lt;/frameworkparam&gt;
 *         &lt;param name="n" node="true" /&gt;
 *       &lt;/nodes&gt;
 *     &lt;/disallow&gt;
 *   &lt;/robots&gt;
 * &lt;/sitemap&gt;
 * </pre>
 *
 * Attributes of &lt;sitemap&gt;:
 * <dl>
 *  <dt>baseurl</dt><dd>Scheme and host to prefix the urls with. Defaults to those of the request.</dd>
 *  <dt>ttl</dt><dd>Seconds a generated sitemap is served before it is generated again. Default 21600 (6 hours).</dd>
 *  <dt>maxurls</dt><dd>Maximum number of urls in one sitemap file. Default (and maximum) 50000.</dd>
 *  <dt>maxbytes</dt><dd>Maximum size of one sitemap file. Default 10485760 (10 MiB), maximum 52428800 (50 MiB).</dd>
 *  <dt>languages</dt><dd>Comma separated languages. If given, every url is listed in every language too, with
 *       hreflang alternates. The language is given to the url converters as the framework parameter named by
 *       <code>localeparameter</code> (default 'userlocale', as used by mmsite's LocaleUtil).</dd>
 *  <dt>directory</dt><dd>Where the generated files are stored. Default the directory 'sitemap' in MMBase's data directory.</dd>
 *  <dt>path</dt><dd>Where {@link SitemapServlet} is mapped, relative to the web application. Default /sitemap.xml.</dd>
 * </dl>
 *
 * The sources are used in the order they appear:
 * <dl>
 *  <dt>&lt;url&gt;</dt><dd>A fixed url, relative to the web application. Attributes changefreq and priority.</dd>
 *  <dt>&lt;nodes&gt;</dt><dd>All nodes of a type (including subtypes) that the anonymous cloud may read,
 *       optionally restricted with &lt;constraint field="" operator="EQUAL" value="" /&gt;. Attribute
 *       <code>page</code> is the page given to the framework (default empty), <code>lastmodified</code> names
 *       a date field for &lt;lastmod&gt;, and <code>changefreq</code> and <code>priority</code> are copied as is.
 *       A &lt;frameworkparam&gt; or &lt;param&gt; (block parameter) with <code>node="true"</code> gets the node
 *       itself as value. See {@link NodesEntries}.</dd>
 *  <dt>&lt;entries class=""&gt;</dt><dd>An implementation of {@link SitemapEntries}, with &lt;param&gt;s.</dd>
 *  <dt>&lt;break /&gt;</dt><dd>Starts a new sitemap file, e.g. to keep things that change often apart
 *       from things that hardly ever do, so that search engines need to fetch less.</dd>
 * </dl>
 *
 * The optional &lt;robots&gt; element configures {@link RobotsServlet}: the lines of &lt;text&gt;
 * are copied (with their indentation removed), followed by a group for all user agents
 * disallowing the urls that the sources in &lt;disallow&gt; produce (and their language alternates),
 * and a line referring to the sitemap. Without &lt;robots&gt;, robots.txt contains just that line.
 * Attribute <code>sitemap="false"</code> leaves that line out.
 *
 * @author Michiel Meeuwissen
 * @since MMBase-1.9.7
 */
public class SitemapConfig {

    public static final int MAX_URLS = 50000;
    public static final long MAX_BYTES = 50L * 1024 * 1024;

    /** The source that only starts a new file. */
    public static final SitemapEntries BREAK = new SitemapEntries() {
        @Override
        public void generate(SitemapContext context, Consumer<SitemapEntry> out) {
        }
        @Override
        public String toString() {
            return "break";
        }
    };

    /** A fixed url. */
    public static class UrlEntries implements SitemapEntries {
        final String path;
        final String changefreq;
        final String priority;
        UrlEntries(String path, String changefreq, String priority) {
            this.path = path;
            this.changefreq = changefreq;
            this.priority = priority;
        }
        @Override
        public void generate(SitemapContext context, Consumer<SitemapEntry> out) {
            out.accept(new SitemapEntry(context.path(path), null, changefreq, priority, null));
        }
        @Override
        public String toString() {
            return "url " + path;
        }
    }

    public final String baseUrl;
    public final long ttl;
    public final int maxUrls;
    public final long maxBytes;
    public final List<Locale> languages = new ArrayList<>();
    public final String localeParameter;
    public final String directory;
    public final String path;
    public final List<SitemapEntries> sources = new ArrayList<>();

    public final String robotsText;
    public final boolean robotsSitemap;
    public final List<SitemapEntries> robotsDisallow = new ArrayList<>();

    public SitemapConfig(Document document) {
        Element root = document.getDocumentElement();
        String base = attr(root, "baseurl");
        baseUrl = base == null ? null : base.replaceAll("/+$", "");
        ttl = number(root, "ttl", 21600) * 1000;
        maxUrls = (int) Math.max(1, Math.min(MAX_URLS, number(root, "maxurls", MAX_URLS)));
        maxBytes = Math.max(1024, Math.min(MAX_BYTES, number(root, "maxbytes", 10 * 1024 * 1024)));
        String langs = attr(root, "languages");
        if (langs != null) {
            for (String l : langs.split("\\s*,\\s*")) {
                if (!l.isEmpty()) {
                    languages.add(new Locale(l));
                }
            }
        }
        localeParameter = attr(root, "localeparameter", "userlocale");
        directory = attr(root, "directory");
        String p = attr(root, "path", "/sitemap.xml");
        path = p.startsWith("/") ? p : "/" + p;
        String text = null;
        boolean robotsSitemapLine = true;
        for (Node n = root.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element && "robots".equals(name((Element) n))) {
                Element robots = (Element) n;
                robotsSitemapLine = Boolean.parseBoolean(attr(robots, "sitemap", "true"));
                for (Element t : children(robots, "text")) {
                    text = (text == null ? "" : text + "\n") + unindent(t.getTextContent());
                }
                for (Element d : children(robots, "disallow")) {
                    sources(d, robotsDisallow);
                }
            }
        }
        robotsText = text;
        robotsSitemap = robotsSitemapLine;
        sources(root, sources);
    }

    private static void sources(Element parent, List<SitemapEntries> sources) {
        for (Node n = parent.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (!(n instanceof Element)) {
                continue;
            }
            Element e = (Element) n;
            switch (name(e)) {
            case "url":
                sources.add(new UrlEntries(e.getTextContent().trim(), attr(e, "changefreq"), attr(e, "priority")));
                break;
            case "nodes":
                sources.add(nodes(e));
                break;
            case "entries":
                sources.add(entries(e));
                break;
            case "break":
                sources.add(BREAK);
                break;
            case "robots":
                if (parent.getParentNode() instanceof Document) {
                    break;
                }
                // fall through
            default:
                throw new IllegalArgumentException("Unknown element <" + name(e) + "> in sitemap configuration");
            }
        }
    }

    /**
     * Removes leading and trailing empty lines, and from every line the leading whitespace.
     */
    static String unindent(String text) {
        StringBuilder b = new StringBuilder();
        for (String line : text.split("\r?\n")) {
            String l = line.replaceAll("^\\s+", "").replaceAll("\\s+$", "");
            if (b.length() > 0 || !l.isEmpty()) {
                b.append(l).append('\n');
            }
        }
        return b.toString().replaceAll("\n+$", "");
    }

    private static NodesEntries nodes(Element e) {
        String type = attr(e, "type");
        if (type == null) {
            throw new IllegalArgumentException("<nodes> without type attribute");
        }
        NodesEntries nodes = new NodesEntries(type, attr(e, "page", ""), attr(e, "lastmodified"), attr(e, "changefreq"), attr(e, "priority"));
        for (Element c : children(e, "constraint")) {
            nodes.constraints.add(new NodesEntries.Constraint(attr(c, "field"), attr(c, "operator", "EQUAL"), attr(c, "value")));
        }
        for (Element p : children(e, "frameworkparam")) {
            nodes.frameworkParams.add(param(p));
        }
        for (Element p : children(e, "param")) {
            nodes.params.add(param(p));
        }
        return nodes;
    }

    private static SitemapEntries entries(Element e) {
        String className = attr(e, "class");
        if (className == null) {
            throw new IllegalArgumentException("<entries> without class attribute");
        }
        SitemapEntries entries;
        try {
            entries = Class.forName(className).asSubclass(SitemapEntries.class).getDeclaredConstructor().newInstance();
        } catch (ReflectiveOperationException | ClassCastException ex) {
            throw new IllegalArgumentException("Cannot instantiate " + className + ": " + ex.getMessage(), ex);
        }
        Map<String, String> params = new LinkedHashMap<>();
        for (Element p : children(e, "param")) {
            params.put(attr(p, "name"), p.getTextContent().trim());
        }
        entries.init(Collections.unmodifiableMap(params));
        return entries;
    }

    private static NodesEntries.Param param(Element e) {
        return new NodesEntries.Param(attr(e, "name"), e.getTextContent().trim(), Boolean.parseBoolean(attr(e, "node", "false")));
    }

    private static String name(Element e) {
        return e.getLocalName() != null ? e.getLocalName() : e.getNodeName();
    }

    private static List<Element> children(Element parent, String name) {
        List<Element> result = new ArrayList<>();
        for (Node n = parent.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element && name.equals(name((Element) n))) {
                result.add((Element) n);
            }
        }
        return result;
    }

    private static String attr(Element e, String name) {
        String v = e.getAttribute(name);
        return v == null || v.trim().isEmpty() ? null : v.trim();
    }

    private static long number(Element e, String name, long def) {
        String v = attr(e, name);
        if (v == null) {
            return def;
        }
        try {
            return Long.parseLong(v);
        } catch (NumberFormatException nfe) {
            throw new IllegalArgumentException("Attribute '" + name + "' of <" + name(e) + "> is not a number: '" + v + "'", nfe);
        }
    }

    private static String attr(Element e, String name, String def) {
        String v = attr(e, name);
        return v == null ? def : v;
    }
}
