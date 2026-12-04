/*

This software is OSI Certified Open Source Software.
OSI Certified is a certification mark of the Open Source Initiative.

The license (Mozilla version 1.0) can be read at the MMBase site.
See http://www.MMBase.org/license

*/
package org.mmbase.sitemap;

import java.util.*;
import java.util.function.Consumer;

import org.mmbase.bridge.*;
import org.mmbase.bridge.util.HugeNodeListIterator;
import org.mmbase.bridge.util.Queries;
import org.mmbase.util.logging.Logger;
import org.mmbase.util.logging.Logging;

/**
 * The entries for all nodes of a certain type (including subtypes) that the cloud can read,
 * optionally constrained. This is the &lt;nodes&gt; element of the configuration, see {@link SitemapConfig}.
 *
 * @author Michiel Meeuwissen
 * @since MMBase-1.9.7
 */
public class NodesEntries implements SitemapEntries {

    private static final Logger log = Logging.getLoggerInstance(NodesEntries.class);

    public static class Param {
        final String name;
        final String value;
        final boolean node;
        public Param(String name, String value, boolean node) {
            this.name = name;
            this.value = value;
            this.node = node;
        }
    }

    public static class Constraint {
        final String field;
        final String operator;
        final String value;
        public Constraint(String field, String operator, String value) {
            this.field = field;
            this.operator = operator;
            this.value = value;
        }
    }

    final String type;
    final String page;
    final String lastModified;
    final String changefreq;
    final String priority;
    final List<Constraint> constraints = new ArrayList<>();
    final List<Param> frameworkParams = new ArrayList<>();
    final List<Param> params = new ArrayList<>();

    public NodesEntries(String type, String page, String lastModified, String changefreq, String priority) {
        this.type = type;
        this.page = page;
        this.lastModified = lastModified;
        this.changefreq = changefreq;
        this.priority = priority;
    }

    @Override
    public void generate(SitemapContext context, Consumer<SitemapEntry> out) {
        NodeQuery query = context.getCloud().getNodeManager(type).createQuery();
        for (Constraint c : constraints) {
            Queries.addConstraint(query, Queries.createConstraint(query, c.field, Queries.getOperator(c.operator), c.value));
        }
        int count = 0;
        HugeNodeListIterator i = new HugeNodeListIterator(query, 1000);
        while (i.hasNext()) {
            final Node node = i.nextNode();
            final Map<String, Object> fp = values(frameworkParams, node);
            final Map<String, Object> p = values(params, node);
            try {
                context.entries(language -> context.url(page, fp, p, language),
                                lastModified == null ? null : node.getDateValue(lastModified),
                                changefreq, priority, out);
                count++;
            } catch (Exception e) {
                log.warn("No url for node " + node.getNumber() + ": " + e.getMessage());
            }
        }
        log.service("Sitemap: " + count + " " + type + " nodes");
    }

    private static Map<String, Object> values(List<Param> list, Node node) {
        Map<String, Object> result = new LinkedHashMap<>();
        for (Param p : list) {
            result.put(p.name, p.node ? node : p.value);
        }
        return result;
    }

    @Override
    public String toString() {
        return "nodes " + type + " " + constraints.size() + " constraints";
    }
}
