/*

This software is OSI Certified Open Source Software.
OSI Certified is a certification mark of the Open Source Initiative.

The license (Mozilla version 1.0) can be read at the MMBase site.
See http://www.MMBase.org/license

*/
package org.mmbase.servlet;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.lang.reflect.Proxy;
import java.util.*;
import java.util.concurrent.*;

import javax.servlet.*;
import javax.servlet.http.*;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.fail;
import static org.junit.Assert.assertTrue;
import org.junit.Test;

/**
 * @author Michiel Meeuwissen
 */
public class BotFilterTest {

    private static final String BROWSER = "Mozilla/5.0 (X11; Linux x86_64; rv:140.0) Gecko/20100101 Firefox/140.0";

    private static HttpServletRequest request(String remote, String forwardedFor, String agent, String path, boolean sessionCookie) {
        return (HttpServletRequest) Proxy.newProxyInstance(BotFilterTest.class.getClassLoader(), new Class<?>[] {HttpServletRequest.class}, (p, m, a) -> {
            switch (m.getName()) {
            case "getRequestURI":  return path;
            case "getContextPath": return "";
            case "getRemoteAddr":  return remote;
            case "getHeader":      return "User-Agent".equals(a[0]) ? agent : "X-Forwarded-For".equals(a[0]) ? forwardedFor : null;
            case "getCookies":     return sessionCookie ? new Cookie[] {new Cookie("JSESSIONID", "x")} : null;
            default:               return null;
            }
        });
    }

    private static FilterConfig config(Map<String, String> params) {
        return new FilterConfig() {
            @Override public String getFilterName() { return "bots"; }
            @Override public ServletContext getServletContext() { return null; }
            @Override public String getInitParameter(String name) { return params.get(name); }
            @Override public Enumeration<String> getInitParameterNames() { return Collections.enumeration(params.keySet()); }
        };
    }

    private static BotFilter filter(String... params) {
        if (params.length % 2 != 0) {
            throw new IllegalArgumentException("Expected name/value pairs");
        }
        Map<String, String> map = new HashMap<>();
        for (int i = 0; i < params.length; i += 2) {
            map.put(params[i], params[i + 1]);
        }
        BotFilter filter = new BotFilter();
        filter.init(config(map));
        return filter;
    }

    private static int run(BotFilter filter, HttpServletRequest request, long chainMillis) throws Exception {
        final int[] status = {200};
        HttpServletResponse response = (HttpServletResponse) Proxy.newProxyInstance(BotFilterTest.class.getClassLoader(), new Class<?>[] {HttpServletResponse.class}, (p, m, a) -> {
            switch (m.getName()) {
            case "setStatus":   status[0] = (Integer) a[0]; return null;
            case "isCommitted": return false;
            case "getWriter":   return new PrintWriter(new StringWriter());
            default:            return null;
            }
        });
        filter.doFilter(request, response, (req, res) -> {
            try {
                Thread.sleep(chainMillis);
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
            }
        });
        return status[0];
    }

    private static Map<Integer, Integer> statuses(List<Future<Integer>> futures) throws Exception {
        Map<Integer, Integer> result = new TreeMap<>();
        for (Future<Integer> f : futures) {
            result.merge(f.get(), 1, Integer::sum);
        }
        return result;
    }

    @Test
    public void blockedAgents() throws Exception {
        BotFilter filter = filter();
        assertEquals(403, run(filter, request("1.2.3.4", null, "Mozilla/5.0 (compatible; GPTBot/1.2)", "/page", false), 0));
        assertEquals(403, run(filter, request("1.2.3.4", null, "", "/", false), 0));
        assertEquals(403, run(filter, request("1.2.3.4", null, null, "/", false), 0));
        assertEquals(200, run(filter, request("1.2.3.4", null, BROWSER, "/", false), 0));
    }

    @Test
    public void staticAndExemptPass() throws Exception {
        BotFilter filter = filter("exempt", "^/(robots\\.txt|feeds/.*)$");
        assertEquals(200, run(filter, request("1.2.3.4", null, "GPTBot", "/robots.txt", false), 0));
        assertEquals(200, run(filter, request("1.2.3.4", null, "GPTBot", "/images/123/foo.jpg", false), 0));
        assertEquals(200, run(filter, request("1.2.3.4", null, "GPTBot", "/feeds/oai/", false), 0));
        assertEquals(403, run(filter, request("1.2.3.4", null, "GPTBot", "/api/", false), 0));
    }

    @Test
    public void disabled() throws Exception {
        BotFilter filter = filter("enabled", "false");
        assertEquals(200, run(filter, request("1.2.3.4", null, "GPTBot", "/", false), 0));
    }

    @Test
    public void rateLimit() throws Exception {
        BotFilter filter = filter("burst", "20");
        Map<Integer, Integer> result = new TreeMap<>();
        for (int i = 0; i < 30; i++) {
            result.merge(run(filter, request("127.0.0.1", "6.6.6.6, 5.5.5.5", BROWSER, "/page/" + i, false), 0), 1, Integer::sum);
        }
        Map<Integer, Integer> expected = new TreeMap<>();
        expected.put(200, 20);
        expected.put(429, 10);
        assertEquals(expected, result);
        // the client is the last X-Forwarded-For entry, the earlier ones can be forged
        assertEquals(429, run(filter, request("127.0.0.1", "5.5.5.5", BROWSER, "/", false), 0));
        assertEquals(200, run(filter, request("127.0.0.1", "6.6.6.6", BROWSER, "/", false), 0));
        // X-Forwarded-For from a public address is not trusted
        assertEquals(200, run(filter, request("8.8.4.4", "5.5.5.5", BROWSER, "/", false), 0));
    }

    @Test
    public void concurrencyPerClient() throws Exception {
        BotFilter filter = filter("maxConcurrentPerClient", "2", "maxConcurrent", "10");
        ExecutorService executor = Executors.newFixedThreadPool(5);
        try {
            List<Future<Integer>> futures = new ArrayList<>();
            for (int i = 0; i < 5; i++) {
                futures.add(executor.submit(() -> run(filter, request("8.8.8.8", null, BROWSER, "/", false), 500)));
            }
            Map<Integer, Integer> expected = new TreeMap<>();
            expected.put(200, 2);
            expected.put(429, 3);
            assertEquals(expected, statuses(futures));
        } finally {
            executor.shutdown();
        }
    }

    @Test
    public void overloadShedsCookielessFirst() throws Exception {
        BotFilter filter = filter("maxConcurrent", "3", "anonymousWaitMillis", "100", "sessionWaitMillis", "5000");
        ExecutorService executor = Executors.newFixedThreadPool(10);
        try {
            List<Future<Integer>> anonymous = new ArrayList<>();
            for (int i = 0; i < 6; i++) {
                final String ip = "9.9.9." + i;
                anonymous.add(executor.submit(() -> run(filter, request(ip, null, BROWSER, "/", false), 800)));
            }
            Thread.sleep(50);
            List<Future<Integer>> withSession = new ArrayList<>();
            for (int i = 0; i < 2; i++) {
                final String ip = "7.7.7." + i;
                withSession.add(executor.submit(() -> run(filter, request(ip, null, BROWSER, "/", true), 100)));
            }
            Map<Integer, Integer> expected = new TreeMap<>();
            expected.put(200, 3);
            expected.put(503, 3);
            assertEquals(expected, statuses(anonymous));
            assertEquals(Collections.singletonMap(200, 2), statuses(withSession));
        } finally {
            executor.shutdown();
        }
    }

    @Test
    public void clientKey() {
        assertEquals("1.2.3.4", BotFilter.clientKey("1.2.3.4"));
        assertEquals("2001:db8:0:1::/64", BotFilter.clientKey("2001:db8:0:1::abcd"));
        assertEquals("2001:db8:0:1::/64", BotFilter.clientKey("2001:DB8:0000:0001:ffff:1:2:3"));
        assertEquals("0:0:0:0::/64", BotFilter.clientKey("::1"));
        assertEquals("fe80:0:0:0::/64", BotFilter.clientKey("fe80::1%eth0"));
        // invalid, but should not fail
        assertEquals("2:3:4:5::/64", BotFilter.clientKey("1::1:2:3:4:5:6:7:8:9"));
        assertEquals("1:2:3:4::/64", BotFilter.clientKey("1:2:3:4:5:6:7:8:9:10"));
    }

    @Test
    public void networkKey() {
        assertEquals("43.173.172.0/24", BotFilter.networkKey("43.173.172.69"));
        assertEquals("2001:db8:0::/48", BotFilter.networkKey("2001:db8:0:1::abcd"));
        assertEquals("2001:db8:5::/48", BotFilter.networkKey("2001:DB8:0005:0001:ffff:1:2:3"));
    }

    @Test
    public void networkRateLimit() throws Exception {
        // every address stays below its own limit, but together they exceed the network's
        BotFilter filter = filter("burst", "20", "networkBurst", "30");
        Map<Integer, Integer> result = new TreeMap<>();
        for (int i = 0; i < 50; i++) {
            result.merge(run(filter, request("43.173.172." + (i % 10), null, BROWSER, "/page/" + i, false), 0), 1, Integer::sum);
        }
        Map<Integer, Integer> expected = new TreeMap<>();
        expected.put(200, 30);
        expected.put(429, 20);
        assertEquals(expected, result);
        // another network is not affected
        assertEquals(200, run(filter, request("43.173.173.1", null, BROWSER, "/", false), 0));
        // and the limit can be disabled
        BotFilter disabled = filter("burst", "20", "networkBurst", "30", "maxConcurrentPerNetwork", "0");
        for (int i = 0; i < 50; i++) {
            assertEquals(200, run(disabled, request("43.173.172." + (i % 10), null, BROWSER, "/page/" + i, false), 0));
        }
    }

    @Test
    public void concurrencyPerNetwork() throws Exception {
        BotFilter filter = filter("maxConcurrentPerClient", "2", "maxConcurrentPerNetwork", "3", "maxConcurrent", "20");
        ExecutorService executor = Executors.newFixedThreadPool(6);
        try {
            List<Future<Integer>> futures = new ArrayList<>();
            for (int i = 0; i < 6; i++) {
                final String ip = "43.135.107." + i;
                futures.add(executor.submit(() -> run(filter, request(ip, null, BROWSER, "/", false), 500)));
            }
            Map<Integer, Integer> expected = new TreeMap<>();
            expected.put(200, 3);
            expected.put(429, 3);
            assertEquals(expected, statuses(futures));
            // all slots are released again
            assertEquals(200, run(filter, request("43.135.107.1", null, BROWSER, "/", false), 0));
        } finally {
            executor.shutdown();
        }
    }

    /**
     * @return status, Set-Cookie header, body
     */
    private static String[] listing(BotFilter filter, String path, String query, String... cookies) throws Exception {
        HttpServletRequest request = (HttpServletRequest) Proxy.newProxyInstance(BotFilterTest.class.getClassLoader(), new Class<?>[] {HttpServletRequest.class}, (p, m, a) -> {
            switch (m.getName()) {
            case "getRequestURI":  return path;
            case "getQueryString": return query;
            case "getContextPath": return "";
            case "getRemoteAddr":  return "1.2.3.4";
            case "getHeader":      return "User-Agent".equals(a[0]) ? BROWSER : null;
            case "getCookies": {
                if (cookies.length == 0) {
                    return null;
                }
                Cookie[] result = new Cookie[cookies.length];
                for (int i = 0; i < cookies.length; i++) {
                    result[i] = new Cookie(cookies[i], "1");
                }
                return result;
            }
            default:               return null;
            }
        });
        final String[] out = {"200", null, null};
        StringWriter body = new StringWriter();
        HttpServletResponse response = (HttpServletResponse) Proxy.newProxyInstance(BotFilterTest.class.getClassLoader(), new Class<?>[] {HttpServletResponse.class}, (p, m, a) -> {
            switch (m.getName()) {
            case "setStatus":   out[0] = String.valueOf(a[0]); return null;
            case "addHeader":   if ("Set-Cookie".equals(a[0])) out[1] = (String) a[1]; return null;
            case "isCommitted": return false;
            case "getWriter":   return new PrintWriter(body);
            default:            return null;
            }
        });
        filter.doFilter(request, response, (req, res) -> out[2] = "page");
        if (out[2] == null) {
            out[2] = body.toString();
        }
        return out;
    }

    @Test
    public void listingOffset() throws Exception {
        BotFilter filter = filter("listingPaths", "^/media/?$", "maxOffset", "1000");
        assertEquals("404", listing(filter, "/media", "offset=1010&max=10", "JSESSIONID")[0]);
        assertEquals("page", listing(filter, "/media", "offset=1000", "JSESSIONID")[2]);
        assertEquals("page", listing(filter, "/media", "x=1&offset=abc")[2]);
        // not a listing path
        assertEquals("page", listing(filter, "/media/123", "offset=5000")[2]);
        // challenge is off by default
        assertEquals("page", listing(filter, "/media", "p=1&offset=10")[2]);
    }

    @Test
    public void listingOffsetStep() throws Exception {
        BotFilter filter = filter("listingPaths", "^/media(\\.[a-z]+)?/?$", "maxOffset", "1000", "offsetStep", "10");
        assertEquals("page", listing(filter, "/media", "q=enschede&offset=30&max=10")[2]);
        assertEquals("page", listing(filter, "/media", "q=enschede&offset=")[2]);
        assertEquals("page", listing(filter, "/media", "q=enschede")[2]);
        assertEquals("404", listing(filter, "/media", "q=enschede&offset=33&max=10")[0]);
        assertEquals("404", listing(filter, "/media.nl/", "q=enschede&offset=33")[0]);
        assertEquals("404", listing(filter, "/media", "q=enschede&offset=-10")[0]);
        assertEquals("404", listing(filter, "/media", "q=enschede&offset=abc")[0]);
        // not a listing path
        assertEquals("page", listing(filter, "/media/123", "offset=33")[2]);
        // without offsetStep, as before
        assertEquals("page", listing(filter("listingPaths", "^/media/?$"), "/media", "offset=33")[2]);

        assertTrue(BotFilter.validOffsets(null, 10));
        assertTrue(BotFilter.validOffsets("offset=0&offset=20", 10));
        assertTrue(!BotFilter.validOffsets("offset=20&offset=21", 10));
    }

    @Test
    public void listingChallenge() throws Exception {
        BotFilter filter = filter("listingPaths", "^/media/?$", "challenge", "true");
        String[] challenged = listing(filter, "/media/", "p=1&sf=date");
        assertEquals("200", challenged[0]);
        assertEquals("bf=1; Path=/; Max-Age=86400; HttpOnly; SameSite=Lax", challenged[1]);
        assertTrue(challenged[2], challenged[2].contains("url=/media/?p=1&amp;sf=date&amp;_c=1"));
        // the reload without the cookie: cookies are disabled
        assertEquals("403", listing(filter, "/media/", "p=1&sf=date&_c=1")[0]);
        // with the challenge cookie, or a session
        assertEquals("page", listing(filter, "/media/", "p=1&sf=date&_c=1", "bf")[2]);
        assertEquals("page", listing(filter, "/media/", "p=1", "JSESSIONID")[2]);
        // without query string
        assertEquals("page", listing(filter, "/media/", null)[2]);
        assertEquals(1000, BotFilter.offset("a=1&offset=1000&offset=5"));
        assertEquals(0, BotFilter.offset(null));
    }

    @Test
    public void notANumber() {
        try {
            filter("burst", "lots");
            fail();
        } catch (IllegalArgumentException iae) {
            assertEquals("Init-param 'burst' of bots is not a number: 'lots'", iae.getMessage());
        }
    }

    private static final String SLOW = "(?i).*(ElevenlabsCrawler|ClaudeBot).*";

    @Test
    public void slowAgentsShareOneLimitOverAddresses() throws Exception {
        BotFilter filter = filter("blockedUserAgents", "(?i).*nothing.*", "slowUserAgents", SLOW, "slowBurst", "3", "slowPagesPerMinute", "6");
        String agent = "Mozilla/5.0 (compatible; ElevenlabsCrawler/1.0; +https://elevenlabs.io/docs/bots)";
        Map<Integer, Integer> result = new TreeMap<>();
        for (int i = 0; i < 10; i++) {
            // every request from another network: per client and per network limits don't apply
            result.merge(run(filter, request("8.8." + i + ".1", null, agent, "/page/" + i, false), 0), 1, Integer::sum);
        }
        Map<Integer, Integer> expected = new TreeMap<>();
        expected.put(200, 3);
        expected.put(429, 7);
        assertEquals(expected, result);
        // another crawler has its own limits
        assertEquals(200, run(filter, request("8.8.20.1", null, "Mozilla/5.0 (compatible; ClaudeBot/1.0)", "/", false), 0));
        // and browsers are not affected
        assertEquals(200, run(filter, request("8.8.1.1", null, BROWSER, "/", false), 0));
    }

    @Test
    public void slowAgentsConcurrency() throws Exception {
        BotFilter filter = filter("blockedUserAgents", "(?i).*nothing.*", "slowUserAgents", SLOW, "slowBurst", "10", "slowMaxConcurrent", "1");
        ExecutorService executor = Executors.newFixedThreadPool(4);
        try {
            List<Future<Integer>> futures = new ArrayList<>();
            for (int i = 0; i < 4; i++) {
                final int n = i;
                futures.add(executor.submit(() -> run(filter, request("8.8." + n + ".1", null, "ClaudeBot", "/page", false), 300)));
            }
            Map<Integer, Integer> expected = new TreeMap<>();
            expected.put(200, 1);
            expected.put(429, 3);
            assertEquals(expected, statuses(futures));
        } finally {
            executor.shutdown();
        }
        // the slot is released again
        assertEquals(200, run(filter, request("8.8.9.1", null, "ClaudeBot", "/page", false), 0));
    }

    @Test
    public void slowAgentKey() throws Exception {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile(SLOW).matcher("Mozilla/5.0 (compatible; ElevenlabsCrawler/1.0)");
        assertTrue(m.matches());
        assertEquals("elevenlabscrawler", BotFilter.slowAgentKey(m));
        m = java.util.regex.Pattern.compile("(?i).*bot.*").matcher("SomeBot");
        assertTrue(m.matches());
        assertEquals("slow", BotFilter.slowAgentKey(m));
    }
}
