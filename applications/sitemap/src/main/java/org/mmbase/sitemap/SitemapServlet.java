/*

This software is OSI Certified Open Source Software.
OSI Certified is a certification mark of the Open Source Initiative.

The license (Mozilla version 1.0) can be read at the MMBase site.
See http://www.MMBase.org/license

*/
package org.mmbase.sitemap;

import java.io.*;

import javax.servlet.ServletException;
import javax.servlet.http.*;

/**
 * Serves the sitemap for search engines. Map it in web.xml, e.g.:
 * <pre>
 * &lt;servlet&gt;
 *   &lt;servlet-name&gt;sitemap&lt;/servlet-name&gt;
 *   &lt;servlet-class&gt;org.mmbase.sitemap.SitemapServlet&lt;/servlet-class&gt;
 * &lt;/servlet&gt;
 * &lt;servlet-mapping&gt;
 *   &lt;servlet-name&gt;sitemap&lt;/servlet-name&gt;
 *   &lt;url-pattern&gt;/sitemap.xml&lt;/url-pattern&gt;
 * &lt;/servlet-mapping&gt;
 * </pre>
 * and refer to it from robots.txt with a line <code>Sitemap: https://www.example.org/sitemap.xml</code>.
 * Make sure no filter (like the FrameworkFilter) interprets /sitemap.xml as one of its own urls.
 *
 * If the sitemap is older than the configured ttl, this starts generating a new one in the
 * background, and meanwhile keeps serving the current one. If there is none yet, it answers 503
 * with Retry-After. Generation can also be scheduled with {@link SitemapJob}.
 *
 * The urls are made by the framework, the same way as &lt;mm:link&gt; makes them. Only nodes that
 * the anonymous cloud can read are listed. See {@link SitemapConfig} for the configuration, read
 * from <code>config/utils/sitemap.xml</code> (init-param <code>config</code>) each time the sitemap is
 * generated.
 *
 * @author Michiel Meeuwissen
 * @since MMBase-1.9.7
 */
public class SitemapServlet extends HttpServlet {

    private static final long serialVersionUID = 1L;

    private transient SitemapGenerator generator;

    @Override
    public void init() throws ServletException {
        String config = getInitParameter("config");
        generator = SitemapGenerator.getInstance(config == null || config.trim().isEmpty() ? SitemapGenerator.DEFAULT_CONFIG : config.trim());
    }

    @Override
    protected long getLastModified(HttpServletRequest request) {
        File file = file(request);
        return file == null ? -1 : file.lastModified() / 1000 * 1000;
    }

    @Override
    protected void doGet(HttpServletRequest request, HttpServletResponse response) throws IOException {
        generator.setRequestBaseUrl(SitemapContext.requestBase(request));
        if (generator.isExpired()) {
            generator.generateInBackground();
        }
        if (generator.getCurrent() == null) {
            response.setHeader("Retry-After", "120");
            response.sendError(HttpServletResponse.SC_SERVICE_UNAVAILABLE, "The sitemap is being generated");
            return;
        }
        File file = file(request);
        if (file == null || !file.isFile()) {
            response.sendError(HttpServletResponse.SC_NOT_FOUND);
            return;
        }
        response.setContentType("application/xml;charset=UTF-8");
        response.setDateHeader("Last-Modified", file.lastModified());
        response.setHeader("Cache-Control", "public, max-age=3600");
        response.setContentLength((int) file.length());
        try (InputStream in = new FileInputStream(file)) {
            OutputStream out = response.getOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
            }
        }
    }

    private File file(HttpServletRequest request) {
        SitemapWriter.Result current = generator.getCurrent();
        if (current == null) {
            return null;
        }
        String p = request.getParameter("page");
        try {
            return current.get(p == null ? 0 : Integer.parseInt(p));
        } catch (NumberFormatException nfe) {
            return null;
        }
    }
}
