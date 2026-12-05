/*

This software is OSI Certified Open Source Software.
OSI Certified is a certification mark of the Open Source Initiative.

The license (Mozilla version 1.0) can be read at the MMBase site.
See http://www.MMBase.org/license

*/
package org.mmbase.servlet;
import java.io.IOException;
import java.io.PrintWriter;
import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.servlet.*;
import javax.servlet.http.*;

import org.mmbase.util.logging.Logger;
import org.mmbase.util.logging.Logging;

/**
 * Sheds bot and overload traffic as cheaply as possible, so that the request threads (and the
 * worker slots of a reverse proxy in front) remain available for humans.
 *
 * Map it as the first filter in web.xml. Per request it does, in this order:
 * <ol>
 *   <li>Static resources and exempt paths pass untouched. By default the exempt paths are only
 *       robots.txt, favicon.ico and the error pages; a site with feeds or an API that harvesters
 *       must be able to reach should add those with the <code>exempt</code> init-param.</li>
 *   <li>Requests with an empty or blocked User-Agent get a 403.</li>
 *   <li>On listing pages (init-param <code>listingPaths</code>, a regular expression on the path):
 *     <ul>
 *       <li>an <code>offset</code> parameter above <code>maxOffset</code> gets a 404;</li>
 *       <li>if <code>offsetStep</code> is set: an <code>offset</code> that is not a number, negative, or not a multiple of
 *           it gets a 404. Such offsets are never produced by a pager, so they only add more URLs for the same results.</li>
 *       <li>if <code>challenge</code> is true: requests with a query string, from clients that send neither a session cookie nor the
 *           challenge cookie, get a tiny page that sets the challenge cookie and reloads itself
 *           (a meta refresh, no JavaScript needed). Browsers pass it at once; crawlers that do not
 *           keep cookies never get to the expensive page. If the cookie is still missing after the
 *           reload, cookies are evidently disabled and a short explanation is shown instead.</li>
 *     </ul>
 *   </li>
 *   <li>Requests with a User-Agent matching <code>slowUserAgents</code> (e.g. AI crawlers, which may index the site, but
 *       slowly) share one token bucket and one limit on concurrent requests per crawler, whatever addresses it uses:
 *       <code>slowPagesPerMinute</code>, <code>slowBurst</code> and <code>slowMaxConcurrent</code>: 429. The crawler is
 *       identified by the first group of the expression that matched, so e.g.
 *       <code>(?i).*(GPTBot|ClaudeBot|ElevenlabsCrawler).*</code> gives each of these its own limits.</li>
 *   <li>A token bucket per client (IPv4 address, or IPv6 /64) limits the page rate: 429.</li>
 *   <li>A second, more generous, token bucket per network (IPv4 /24, or IPv6 /48) does the same for
 *       scrapers that spread their requests over many addresses of the same (cloud) network, each of
 *       which stays below the per client limits: 429.</li>
 *   <li>A per client and a per network limit on concurrent page requests: 429.</li>
 *   <li>A global limit on concurrent page requests. Clients that present a session cookie may
 *       wait for a slot for a while; clients without one (bots, mostly) wait only briefly: 503.</li>
 * </ol>
 * It also gives sessions created for cookieless clients a short timeout, since such clients
 * never come back to them, and restores the normal timeout once a client does present the cookie.
 *
 * Init-params (defaults between brackets): <code>enabled</code> (true), <code>pagesPerMinute</code> (60),
 * <code>burst</code> (20), <code>maxConcurrentPerClient</code> (4), <code>networkPagesPerMinute</code> (240),
 * <code>networkBurst</code> (60), <code>maxConcurrentPerNetwork</code> (12; 0 disables the network limits),
 * <code>maxConcurrent</code> (40; keep
 * well below the container's thread count), <code>sessionWaitMillis</code> (15000),
 * <code>anonymousWaitMillis</code> (1000), <code>newSessionTimeout</code> (120 s),
 * <code>sessionTimeout</code> (1800 s), <code>sessionCookieName</code> (JSESSIONID), and the regular
 * expressions <code>blockedUserAgents</code>, <code>staticResources</code> and <code>exempt</code>, which
 * match the User-Agent header and the path within the context. For listing pages: <code>listingPaths</code>
 * (regular expression, default none), <code>maxOffset</code> (0: no maximum), <code>offsetStep</code> (0: no check), <code>challenge</code> (false)
 * and <code>challengeCookieName</code> (bf). For crawlers that must be slowed down: <code>slowUserAgents</code> (regular
 * expression, default none), <code>slowPagesPerMinute</code> (6), <code>slowBurst</code> (5) and
 * <code>slowMaxConcurrent</code> (1).
 *
 * Every 5 minutes it logs (on 'service' level) how many requests it passed, blocked, rate limited and shed.
 *
 * @author Michiel Meeuwissen
 * @since MMBase-1.9.7
 */
public class BotFilter implements Filter {

    private static final Logger log = Logging.getLoggerInstance(BotFilter.class);

    static final String DEFAULT_BLOCKED_AGENTS =
        "(?i).*(GPTBot|ChatGPT-User|OAI-SearchBot|ClaudeBot|Claude-Web|anthropic-ai|CCBot|Bytespider|" +
        "Amazonbot|meta-externalagent|meta-externalfetcher|FacebookBot|PerplexityBot|Applebot-Extended|" +
        "cohere-ai|Diffbot|ImagesiftBot|Timpibot|omgili|YouBot|AhrefsBot|SemrushBot|MJ12bot|DotBot|" +
        "PetalBot|DataForSeoBot|BLEXBot|Barkrowler|SeekportBot|serpstatbot|AwarioBot|MauiBot|" +
        "Scrapy|python-requests|python-urllib|aiohttp|Go-http-client|okhttp|HeadlessChrome).*";

    static final String DEFAULT_STATIC =
        "(?i)(.*\\.(ico|jpe?g|gif|png|svg|webp|css|js|woff2?|otf|ttf|map|swf|jar|class)$)|" +
        "^/(images|attachments|files|mmbase/style)/.*";

    static final String DEFAULT_EXEMPT = "^/(robots\\.txt|favicon\\.ico|errorpages/.*)$";

    static final String CHALLENGE_PARAMETER = "_c";

    private boolean enabled = true;
    private Pattern listingPaths;
    private int maxOffset;
    private int offsetStep;
    private boolean challenge;
    private String challengeCookieName = "bf";
    private Pattern blockedAgents;
    private Pattern slowAgents;
    private double slowRatePerSecond;
    private double slowBurst;
    private int slowMaxConcurrent;
    private Pattern staticResources;
    private Pattern exempt;

    private double ratePerSecond;
    private double burst;
    private int maxConcurrentPerClient;
    private double networkRatePerSecond;
    private double networkBurst;
    private int maxConcurrentPerNetwork;
    private int maxConcurrent;
    private long sessionWaitMillis;
    private long anonymousWaitMillis;
    private int newSessionTimeout;
    private int sessionTimeout;
    private String sessionCookieName = "JSESSIONID";

    private Semaphore global;
    private final Map<String, Client> clients = new ConcurrentHashMap<>();
    private final Map<String, Client> networks = new ConcurrentHashMap<>();
    private final Map<String, Client> agents = new ConcurrentHashMap<>();
    private final AtomicLong lastCleanup = new AtomicLong(System.currentTimeMillis());

    private final AtomicLong blocked = new AtomicLong();
    private final AtomicLong rateLimited = new AtomicLong();
    private final AtomicLong shed = new AtomicLong();
    private final AtomicLong passed = new AtomicLong();
    private final AtomicLong challenged = new AtomicLong();
    private final AtomicLong tooDeep = new AtomicLong();
    private final AtomicLong slowed = new AtomicLong();
    private final AtomicLong lastReport = new AtomicLong(System.currentTimeMillis());

    static final class Client {
        double tokens;
        long lastRefill;
        volatile long lastSeen;
        final AtomicInteger inFlight = new AtomicInteger();

        Client(double tokens, long now) {
            this.tokens = tokens;
            this.lastRefill = now;
            this.lastSeen = now;
        }

        synchronized boolean take(double ratePerSecond, double burst, long now) {
            tokens = Math.min(burst, tokens + (now - lastRefill) * ratePerSecond / 1000d);
            lastRefill = now;
            lastSeen = now;
            if (tokens >= 1d) {
                tokens -= 1d;
                return true;
            }
            return false;
        }
    }

    @Override
    public void init(FilterConfig config) {
        enabled = Boolean.parseBoolean(param(config, "enabled", "true"));
        blockedAgents = Pattern.compile(param(config, "blockedUserAgents", DEFAULT_BLOCKED_AGENTS));
        String slow = param(config, "slowUserAgents", "");
        slowAgents = slow.isEmpty() ? null : Pattern.compile(slow);
        slowRatePerSecond = number(config, "slowPagesPerMinute", 6) / 60d;
        slowBurst = number(config, "slowBurst", 5);
        slowMaxConcurrent = (int) number(config, "slowMaxConcurrent", 1);
        staticResources = Pattern.compile(param(config, "staticResources", DEFAULT_STATIC));
        exempt = Pattern.compile(param(config, "exempt", DEFAULT_EXEMPT));
        ratePerSecond = number(config, "pagesPerMinute", 60) / 60d;
        burst = number(config, "burst", 20);
        maxConcurrentPerClient = (int) number(config, "maxConcurrentPerClient", 4);
        networkRatePerSecond = number(config, "networkPagesPerMinute", 240) / 60d;
        networkBurst = number(config, "networkBurst", 60);
        maxConcurrentPerNetwork = (int) number(config, "maxConcurrentPerNetwork", 12);
        maxConcurrent = (int) number(config, "maxConcurrent", 40);
        sessionWaitMillis = (long) number(config, "sessionWaitMillis", 15000);
        anonymousWaitMillis = (long) number(config, "anonymousWaitMillis", 1000);
        newSessionTimeout = (int) number(config, "newSessionTimeout", 120);
        sessionTimeout = (int) number(config, "sessionTimeout", 1800);
        sessionCookieName = param(config, "sessionCookieName", sessionCookieName);
        String listing = param(config, "listingPaths", "");
        listingPaths = listing.isEmpty() ? null : Pattern.compile(listing);
        maxOffset = (int) number(config, "maxOffset", 0);
        offsetStep = (int) number(config, "offsetStep", 0);
        challenge = Boolean.parseBoolean(param(config, "challenge", "false"));
        challengeCookieName = param(config, "challengeCookieName", challengeCookieName);
        global = new Semaphore(maxConcurrent, true);
        log.info("BotFilter enabled=" + enabled + " pagesPerMinute=" + (ratePerSecond * 60) + " burst=" + burst +
                 " maxConcurrentPerClient=" + maxConcurrentPerClient +
                 " networkPagesPerMinute=" + (networkRatePerSecond * 60) + " networkBurst=" + networkBurst +
                 " maxConcurrentPerNetwork=" + maxConcurrentPerNetwork + " maxConcurrent=" + maxConcurrent +
                 " listingPaths=" + listingPaths + " maxOffset=" + maxOffset + " offsetStep=" + offsetStep + " challenge=" + challenge +
                 " slowUserAgents=" + slowAgents + " slowPagesPerMinute=" + (slowRatePerSecond * 60) + " slowBurst=" + slowBurst +
                 " slowMaxConcurrent=" + slowMaxConcurrent);
    }

    private static double number(FilterConfig config, String name, double def) {
        String value = param(config, name, null);
        if (value == null) {
            return def;
        }
        try {
            return Double.parseDouble(value);
        } catch (NumberFormatException nfe) {
            throw new IllegalArgumentException("Init-param '" + name + "' of " + config.getFilterName() + " is not a number: '" + value + "'", nfe);
        }
    }

    private static String param(FilterConfig config, String name, String def) {
        String value = config.getInitParameter(name);
        return value == null || value.trim().isEmpty() ? def : value.trim();
    }

    @Override
    public void doFilter(ServletRequest req, ServletResponse res, FilterChain chain) throws IOException, ServletException {
        if (!enabled || !(req instanceof HttpServletRequest)) {
            chain.doFilter(req, res);
            return;
        }
        HttpServletRequest request = (HttpServletRequest) req;
        HttpServletResponse response = (HttpServletResponse) res;
        String path = request.getRequestURI().substring(request.getContextPath().length());

        if (staticResources.matcher(path).matches() || exempt.matcher(path).matches()) {
            chain.doFilter(req, res);
            return;
        }
        long now = System.currentTimeMillis();
        report(now);

        String agent = request.getHeader("User-Agent");
        if (agent == null || agent.trim().isEmpty() || blockedAgents.matcher(agent).matches()) {
            blocked.incrementAndGet();
            if (log.isDebugEnabled()) {
                log.debug("Blocked " + clientAddress(request) + " " + agent + " " + path);
            }
            reject(response, HttpServletResponse.SC_FORBIDDEN, 0, "Automated access to this site is not allowed. See /robots.txt.");
            return;
        }

        if (listingPaths != null && listingPaths.matcher(path).matches()) {
            String query = request.getQueryString();
            if (maxOffset > 0 && offset(query) > maxOffset) {
                tooDeep.incrementAndGet();
                reject(response, HttpServletResponse.SC_NOT_FOUND, 0,
                       "Results beyond " + maxOffset + " are not available. Please refine your search, or reverse the sort order.");
                return;
            }
            if (offsetStep > 0 && !validOffsets(query, offsetStep)) {
                tooDeep.incrementAndGet();
                reject(response, HttpServletResponse.SC_NOT_FOUND, 0, "No such page of results.");
                return;
            }
            if (challenge && query != null && !query.isEmpty() && !hasCookie(request, sessionCookieName) && !hasCookie(request, challengeCookieName)) {
                challenged.incrementAndGet();
                challenge(request, response, query);
                return;
            }
        }

        Client agentLimit = null;
        if (slowAgents != null) {
            Matcher matcher = slowAgents.matcher(agent);
            if (matcher.matches()) {
                String key = slowAgentKey(matcher);
                agentLimit = client(agents, key, slowBurst, now);
                if (!agentLimit.take(slowRatePerSecond, slowBurst, now)) {
                    slowed.incrementAndGet();
                    reject(response, 429, (int) Math.ceil(1 / slowRatePerSecond), "Too many requests from " + key + ". Please slow down.");
                    return;
                }
                if (agentLimit.inFlight.incrementAndGet() > slowMaxConcurrent) {
                    agentLimit.inFlight.decrementAndGet();
                    slowed.incrementAndGet();
                    reject(response, 429, (int) Math.ceil(1 / slowRatePerSecond), "Too many simultaneous requests from " + key + ". Please slow down.");
                    return;
                }
            }
        }
        try {
            limited(request, response, chain, path, now);
        } finally {
            if (agentLimit != null) {
                agentLimit.inFlight.decrementAndGet();
            }
        }
    }

    /**
     * The key for the limits of a 'slow' user agent: the first group of the slowUserAgents expression that matched (so
     * every crawler gets its own limits, whatever address it comes from), or else the whole match.
     */
    static String slowAgentKey(Matcher matcher) {
        for (int i = 1; i <= matcher.groupCount(); i++) {
            if (matcher.group(i) != null) {
                return matcher.group(i).toLowerCase();
            }
        }
        return "slow";
    }

    private void limited(HttpServletRequest request, HttpServletResponse response, FilterChain chain, String path, long now) throws IOException, ServletException {
        ServletRequest req = request;
        ServletResponse res = response;
        String address = clientAddress(request);
        Client client = client(clients, clientKey(address), burst, now);
        Client network = maxConcurrentPerNetwork > 0 ? client(networks, networkKey(address), networkBurst, now) : null;
        if (!client.take(ratePerSecond, burst, now)) {
            rateLimited.incrementAndGet();
            reject(response, 429, (int) Math.ceil(1 / ratePerSecond), "Too many requests. Please slow down.");
            return;
        }
        if (network != null && !network.take(networkRatePerSecond, networkBurst, now)) {
            rateLimited.incrementAndGet();
            if (log.isDebugEnabled()) {
                log.debug("Rate limited network " + networkKey(address) + " (" + address + ") " + path);
            }
            reject(response, 429, (int) Math.ceil(1 / networkRatePerSecond), "Too many requests from your network. Please slow down.");
            return;
        }
        if (client.inFlight.incrementAndGet() > maxConcurrentPerClient) {
            client.inFlight.decrementAndGet();
            rateLimited.incrementAndGet();
            reject(response, 429, 5, "Too many simultaneous requests. Please slow down.");
            return;
        }
        if (network != null && network.inFlight.incrementAndGet() > maxConcurrentPerNetwork) {
            network.inFlight.decrementAndGet();
            client.inFlight.decrementAndGet();
            rateLimited.incrementAndGet();
            reject(response, 429, 5, "Too many simultaneous requests from your network. Please slow down.");
            return;
        }
        try {
            boolean hasSession = hasCookie(request, sessionCookieName);
            boolean acquired;
            try {
                acquired = global.tryAcquire(hasSession ? sessionWaitMillis : anonymousWaitMillis, TimeUnit.MILLISECONDS);
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
                acquired = false;
            }
            if (!acquired) {
                shed.incrementAndGet();
                reject(response, HttpServletResponse.SC_SERVICE_UNAVAILABLE, 30, "The site is very busy at the moment. Please try again shortly.");
                return;
            }
            try {
                passed.incrementAndGet();
                chain.doFilter(req, res);
            } finally {
                global.release();
                adjustSessionTimeout(request, hasSession);
            }
        } finally {
            client.inFlight.decrementAndGet();
            if (network != null) {
                network.inFlight.decrementAndGet();
            }
            cleanup(now);
        }
    }

    private static Client client(Map<String, Client> map, String key, double burst, long now) {
        Client client = map.get(key);
        if (client == null) {
            Client created = new Client(burst, now);
            client = map.putIfAbsent(key, created);
            if (client == null) {
                client = created;
            }
        }
        return client;
    }

    /**
     * A session made for a client that sent no session cookie is short-lived, because most such
     * clients are bots that will never send it back. A client that does send it back gets the
     * normal timeout.
     */
    private void adjustSessionTimeout(HttpServletRequest request, boolean hadSessionCookie) {
        try {
            HttpSession session = request.getSession(false);
            if (session == null) {
                return;
            }
            if (!hadSessionCookie && session.isNew()) {
                session.setMaxInactiveInterval(newSessionTimeout);
            } else if (hadSessionCookie && session.getMaxInactiveInterval() == newSessionTimeout) {
                session.setMaxInactiveInterval(sessionTimeout);
            }
        } catch (IllegalStateException ise) {
            // session was invalidated during the request (e.g. logout)
        }
    }

    private static boolean hasCookie(HttpServletRequest request, String name) {
        Cookie[] cookies = request.getCookies();
        if (cookies != null) {
            for (Cookie c : cookies) {
                if (name.equals(c.getName())) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * The value of the offset parameter in the query string, or 0. The query string is parsed by
     * hand, because calling getParameter would fix the request's character encoding before the
     * later filters get to set it.
     */
    static long offset(String query) {
        if (query == null) {
            return 0;
        }
        long result = 0;
        for (String pair : query.split("&")) {
            if (pair.startsWith("offset=")) {
                try {
                    result = Math.max(result, Long.parseLong(pair.substring("offset=".length()).trim()));
                } catch (NumberFormatException nfe) {
                    // ignored, the page itself deals with it
                }
            }
        }
        return result;
    }

    /**
     * Whether all offset parameters in the query string are non-negative multiples of <code>step</code>. An empty
     * value counts as 0.
     * @since MMBase-1.9.7
     */
    static boolean validOffsets(String query, int step) {
        if (query == null) {
            return true;
        }
        for (String pair : query.split("&")) {
            if (pair.startsWith("offset=")) {
                String value = pair.substring("offset=".length()).trim();
                if (value.isEmpty()) {
                    continue;
                }
                try {
                    long offset = Long.parseLong(value);
                    if (offset < 0 || offset % step != 0) {
                        return false;
                    }
                } catch (NumberFormatException nfe) {
                    return false;
                }
            }
        }
        return true;
    }

    private void challenge(HttpServletRequest request, HttpServletResponse response, String query) throws IOException {
        response.setHeader("Cache-Control", "no-store");
        response.setHeader("X-Robots-Tag", "noindex, nofollow");
        response.setContentType("text/html;charset=UTF-8");
        boolean retried = query.equals(CHALLENGE_PARAMETER + "=1") || query.endsWith("&" + CHALLENGE_PARAMETER + "=1");
        PrintWriter w = response.getWriter();
        if (retried) {
            response.setStatus(HttpServletResponse.SC_FORBIDDEN);
            w.println("<!DOCTYPE html><html><head><title>Cookies required</title></head><body>" +
                      "<p>Browsing and searching this site needs cookies. Please enable them and try again.</p></body></html>");
        } else {
            String target = escape(request.getRequestURI() + "?" + query + "&" + CHALLENGE_PARAMETER + "=1");
            response.setStatus(HttpServletResponse.SC_OK);
            response.addHeader("Set-Cookie", challengeCookieName + "=1; Path=/; Max-Age=86400; HttpOnly; SameSite=Lax");
            w.println("<!DOCTYPE html><html><head><meta http-equiv=\"refresh\" content=\"0; url=" + target + "\">" +
                      "<title>One moment</title></head><body><p><a href=\"" + target + "\">Continue</a></p></body></html>");
        }
        w.flush();
    }

    private static String escape(String s) {
        return s.replace("&", "&amp;").replace("\"", "&quot;").replace("<", "&lt;").replace(">", "&gt;");
    }

    private static void reject(HttpServletResponse response, int status, int retryAfter, String message) throws IOException {
        if (response.isCommitted()) {
            return;
        }
        response.setStatus(status);
        if (retryAfter > 0) {
            response.setHeader("Retry-After", String.valueOf(retryAfter));
        }
        response.setHeader("Cache-Control", "no-store");
        response.setContentType("text/plain;charset=UTF-8");
        PrintWriter w = response.getWriter();
        w.println(message);
        w.flush();
    }

    /**
     * The address of the client. Behind the Apache reverse proxy the socket address is the
     * proxy's, and the client is the last entry of X-Forwarded-For (the one the proxy added;
     * earlier entries are supplied by the client and can be forged). This is only trusted when the
     * socket address is a private or loopback one. If Tomcat's RemoteIpValve is configured, the
     * remote address is already the client's.
     */
    static String clientAddress(HttpServletRequest request) {
        String remote = request.getRemoteAddr();
        String forwarded = request.getHeader("X-Forwarded-For");
        if (forwarded != null && !forwarded.trim().isEmpty() && isPrivate(remote)) {
            int comma = forwarded.lastIndexOf(',');
            return forwarded.substring(comma + 1).trim();
        }
        return remote;
    }

    static boolean isPrivate(String address) {
        if (address == null) {
            return false;
        }
        return address.startsWith("10.") || address.startsWith("127.") || address.startsWith("192.168.") ||
            address.matches("172\\.(1[6-9]|2[0-9]|3[01])\\..*") ||
            address.equals("::1") || address.equals("0:0:0:0:0:0:0:1") ||
            address.toLowerCase().startsWith("fc") || address.toLowerCase().startsWith("fd");
    }

    /**
     * IPv4 addresses are used as is. IPv6 addresses are reduced to their /64 prefix, since one
     * client typically has a whole /64 to rotate through.
     */
    static String clientKey(String address) {
        if (address == null || address.indexOf(':') < 0) {
            return address;
        }
        return prefix(groups(address), 4, 64);
    }

    /**
     * The network of an address: for IPv4 its /24, for IPv6 its /48. Scrapers on cloud platforms
     * rotate through many addresses of such a network.
     */
    static String networkKey(String address) {
        if (address == null) {
            return null;
        }
        if (address.indexOf(':') < 0) {
            int dot = address.lastIndexOf('.');
            return (dot < 0 ? address : address.substring(0, dot)) + ".0/24";
        }
        return prefix(groups(address), 3, 48);
    }

    private static String prefix(String[] groups, int count, int bits) {
        StringBuilder key = new StringBuilder();
        for (int i = 0; i < count; i++) {
            key.append(groups[i].replaceFirst("^0+(?=.)", "")).append(':');
        }
        return key.append(":/").append(bits).toString();
    }

    /**
     * The 8 groups of an IPv6 address, with the :: expanded.
     */
    private static String[] groups(String address) {
        String a = address.toLowerCase();
        int zone = a.indexOf('%');
        if (zone >= 0) {
            a = a.substring(0, zone);
        }
        String[] groups = new String[8];
        int doubleColon = a.indexOf("::");
        String[] head;
        String[] tail;
        if (doubleColon >= 0) {
            head = split(a.substring(0, doubleColon));
            tail = split(a.substring(doubleColon + 2));
        } else {
            head = split(a);
            tail = new String[0];
        }
        for (int i = 0; i < 8; i++) {
            groups[i] = "0";
        }
        for (int i = 0; i < head.length && i < 8; i++) {
            groups[i] = head[i];
        }
        // a valid address has at most 8 groups; of an invalid one, use the last ones
        int t = Math.min(tail.length, 8);
        for (int i = 0; i < t; i++) {
            groups[8 - t + i] = tail[tail.length - t + i];
        }
        return groups;
    }

    private static String[] split(String s) {
        return s.isEmpty() ? new String[0] : s.split(":");
    }

    private void cleanup(long now) {
        long last = lastCleanup.get();
        if (now - last < 60_000 || !lastCleanup.compareAndSet(last, now)) {
            return;
        }
        long idle = (long) (Math.max(burst / ratePerSecond, 60) * 1000) + 60_000;
        long networkIdle = networkRatePerSecond > 0 ? (long) (Math.max(networkBurst / networkRatePerSecond, 60) * 1000) + 60_000 : idle;
        cleanup(clients, now, idle);
        cleanup(networks, now, networkIdle);
        if (slowRatePerSecond > 0) {
            cleanup(agents, now, (long) (Math.max(slowBurst / slowRatePerSecond, 60) * 1000) + 60_000);
        }
    }

    private static void cleanup(Map<String, Client> map, long now, long idle) {
        Iterator<Client> it = map.values().iterator();
        while (it.hasNext()) {
            Client c = it.next();
            if (now - c.lastSeen > idle && c.inFlight.get() == 0) {
                it.remove();
            }
        }
    }

    private void report(long now) {
        long last = lastReport.get();
        if (now - last < 300_000 || !lastReport.compareAndSet(last, now)) {
            return;
        }
        long b = blocked.getAndSet(0), r = rateLimited.getAndSet(0), s = shed.getAndSet(0), p = passed.getAndSet(0);
        long c = challenged.getAndSet(0), d = tooDeep.getAndSet(0), sl = slowed.getAndSet(0);
        log.service("Last " + ((now - last) / 1000) + "s: passed=" + p + " blocked=" + b + " challenged=" + c +
                    " toodeep=" + d + " ratelimited=" + r + " slowed=" + sl +
                    " shed=" + s + " clients=" + clients.size() + " networks=" + networks.size() + " busy=" + (maxConcurrent - global.availablePermits()));
    }

    @Override
    public void destroy() {
        clients.clear();
        networks.clear();
        agents.clear();
    }
}
