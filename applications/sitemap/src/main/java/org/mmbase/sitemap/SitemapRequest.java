/*

This software is OSI Certified Open Source Software.
OSI Certified is a certification mark of the Open Source Initiative.

The license (Mozilla version 1.0) can be read at the MMBase site.
See http://www.MMBase.org/license

*/
package org.mmbase.sitemap;

import java.net.URI;
import java.util.*;

import org.mmbase.bridge.mock.jsp.MockHttpServletRequest;
import org.mmbase.module.core.MMBaseContext;

/**
 * The request on behalf of which the framework makes the urls, when generating the sitemap
 * without an actual request (in the background, or from a cron job). It is a GET for the
 * sitemap itself, on the configured base url, without a locale, with working attributes.
 *
 * @author Michiel Meeuwissen
 * @since MMBase-1.9.7
 */
class SitemapRequest extends MockHttpServletRequest {

    private final Map<String, Object> attributes = new HashMap<>();
    private final URI base;
    private final String contextPath;
    private final String servletPath;

    SitemapRequest(String baseUrl, String servletPath) {
        super(MMBaseContext.getServletContext());
        this.base = URI.create(baseUrl);
        String root = MMBaseContext.getHtmlRootUrlPath();
        this.contextPath = root == null ? "" : root.replaceAll("/+$", "");
        this.servletPath = servletPath;
    }

    @Override
    public String getMethod() {
        return "GET";
    }
    @Override
    public String getScheme() {
        return base.getScheme();
    }
    @Override
    public String getServerName() {
        return base.getHost();
    }
    @Override
    public int getServerPort() {
        return base.getPort() > 0 ? base.getPort() : ("https".equals(base.getScheme()) ? 443 : 80);
    }
    @Override
    public boolean isSecure() {
        return "https".equals(base.getScheme());
    }
    @Override
    public String getContextPath() {
        return contextPath;
    }
    @Override
    public String getServletPath() {
        return servletPath;
    }
    @Override
    public String getRequestURI() {
        return contextPath + servletPath;
    }
    @Override
    public StringBuffer getRequestURL() {
        return new StringBuffer(base.getScheme() + "://" + base.getRawAuthority() + getRequestURI());
    }
    @Override
    public String getQueryString() {
        return null;
    }
    @Override
    public Object getAttribute(String name) {
        return attributes.get(name);
    }
    @Override
    public Enumeration getAttributeNames() {
        return Collections.enumeration(new ArrayList<>(attributes.keySet()));
    }
    @Override
    public void setAttribute(String name, Object o) {
        if (o == null) {
            attributes.remove(name);
        } else {
            attributes.put(name, o);
        }
    }
    @Override
    public void removeAttribute(String name) {
        attributes.remove(name);
    }
    @Override
    public Locale getLocale() {
        return Locale.getDefault();
    }
    @Override
    public Enumeration getLocales() {
        return Collections.enumeration(Collections.singletonList(getLocale()));
    }
}
