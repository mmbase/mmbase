/*

This software is OSI Certified Open Source Software.
OSI Certified is a certification mark of the Open Source Initiative.

The license (Mozilla version 1.0) can be read at the MMBase site.
See http://www.MMBase.org/license

*/
package org.mmbase.sitemap;

import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.function.Consumer;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;

import org.mmbase.bridge.Cloud;
import org.mmbase.framework.Framework;
import org.mmbase.framework.FrameworkException;
import org.mmbase.framework.FrameworkFilter;
import org.mmbase.util.functions.Parameter;
import org.mmbase.util.functions.Parameters;

/**
 * What {@link SitemapEntries} need while generating: the (anonymous) cloud, and the means to make
 * absolute urls, the way &lt;mm:link&gt; would make them.
 *
 * @author Michiel Meeuwissen
 * @since MMBase-1.9.7
 */
public class SitemapContext {

    /**
     * Produces the absolute url of something in a certain language (<code>null</code>: the default url).
     */
    @FunctionalInterface
    public interface Urls {
        String url(Locale language) throws Exception;
    }

    private final HttpServletRequest request;
    private final Cloud cloud;
    private final String baseUrl;
    private final String contextPath;
    private final List<Locale> languages;
    private final String localeParameter;
    private final Framework framework;
    private final Parameters frameworkParameters;

    /**
     * @param response may be <code>null</code>
     * @param baseUrl scheme and host to make urls absolute with
     */
    public SitemapContext(HttpServletRequest request, HttpServletResponse response, Cloud cloud, SitemapConfig config, String baseUrl) {
        this.request = request;
        this.cloud = cloud;
        this.baseUrl = baseUrl.replaceAll("/+$", "");
        this.contextPath = request.getContextPath();
        this.languages = Collections.unmodifiableList(config.languages);
        this.localeParameter = config.localeParameter;
        this.framework = Framework.getInstance();
        Parameters filterParameters = (Parameters) request.getAttribute(FrameworkFilter.PARAMS_KEY);
        this.frameworkParameters = filterParameters == null ? framework.createParameters() : new Parameters(filterParameters);
        frameworkParameters.setAutoCasting(true);
        frameworkParameters.setIfDefined(Parameter.REQUEST, request);
        if (response != null) {
            frameworkParameters.setIfDefined(Parameter.RESPONSE, response);
        }
        frameworkParameters.setIfDefined(Parameter.CLOUD, cloud);
    }

    public Cloud getCloud() {
        return cloud;
    }

    public HttpServletRequest getRequest() {
        return request;
    }

    public String getBaseUrl() {
        return baseUrl;
    }

    public List<Locale> getLanguages() {
        return languages;
    }

    /**
     * The absolute url the framework makes for the given page and parameters, in the given language.
     * @param frameworkParams e.g. component, block, and a node for the url converter
     * @param params block parameters
     * @param language <code>null</code> for the default url
     */
    public String url(String page, Map<String, ?> frameworkParams, Map<String, ?> params, Locale language) throws FrameworkException {
        Parameters fp = new Parameters(frameworkParameters);
        fp.setAutoCasting(true);
        for (Map.Entry<String, ?> e : frameworkParams.entrySet()) {
            fp.set(e.getKey(), e.getValue());
        }
        fp.setIfDefined(localeParameter, language);
        String url = framework.getUrl(page == null ? "" : page, params == null ? Collections.<String, Object>emptyMap() : params, fp, false);
        if (url.startsWith("/") && !contextPath.isEmpty() && !url.startsWith(contextPath + "/")) {
            url = contextPath + url;
        }
        return absolute(url);
    }

    /**
     * Makes an url relative to the root of the web application absolute.
     */
    public String path(String path) {
        return absolute(contextPath + (path.startsWith("/") ? "" : "/") + path);
    }

    /**
     * Makes the url absolute, and percent-encodes the characters that may not appear in it as is
     * (anything outside printable ASCII).
     */
    public String absolute(String url) {
        return absolute(baseUrl, url);
    }

    /**
     * Produces the entry for the default url, and if languages are configured, one for every
     * language too, all with the same set of hreflang alternates (plus x-default). If the urls
     * don't depend on the language, just the one entry is produced.
     */
    public void entries(Urls urls, Date lastModified, String changefreq, String priority, Consumer<SitemapEntry> out) throws Exception {
        String loc = urls.url(null);
        Map<String, String> alternates = new LinkedHashMap<>();
        for (Locale language : languages) {
            String alternate = urls.url(language);
            if (!alternate.equals(loc)) {
                alternates.put(language.toString(), alternate);
            }
        }
        if (alternates.isEmpty()) {
            out.accept(new SitemapEntry(loc, lastModified, changefreq, priority, null));
        } else {
            alternates.put("x-default", loc);
            for (String l : new LinkedHashSet<>(alternates.values())) {
                out.accept(new SitemapEntry(l, lastModified, changefreq, priority, alternates));
            }
        }
    }

    static String absolute(String base, String url) {
        String abs = url.startsWith("http://") || url.startsWith("https://") ? url : base + (url.startsWith("/") ? "" : "/") + url;
        StringBuilder b = new StringBuilder(abs.length());
        for (byte by : abs.getBytes(StandardCharsets.UTF_8)) {
            int c = by & 0xff;
            if (c <= 0x20 || c >= 0x7f) {
                b.append('%').append(Character.toUpperCase(Character.forDigit(c >> 4, 16))).append(Character.toUpperCase(Character.forDigit(c & 0xf, 16)));
            } else {
                b.append((char) c);
            }
        }
        return b.toString();
    }

    /**
     * The scheme and host of the request, as the client used them (a proxy in front may tell with
     * the X-Forwarded-Proto and X-Forwarded-Host headers).
     */
    static String requestBase(HttpServletRequest request) {
        String scheme = first(request.getHeader("X-Forwarded-Proto"));
        String host = first(request.getHeader("X-Forwarded-Host"));
        if (scheme == null) {
            scheme = request.getScheme();
        }
        if (host == null) {
            host = request.getServerName();
            int port = request.getServerPort();
            if (!(("http".equals(scheme) && port == 80) || ("https".equals(scheme) && port == 443))) {
                host += ":" + port;
            }
        }
        return scheme + "://" + host;
    }

    private static String first(String header) {
        if (header == null || header.trim().isEmpty()) {
            return null;
        }
        return header.split(",")[0].trim();
    }
}
