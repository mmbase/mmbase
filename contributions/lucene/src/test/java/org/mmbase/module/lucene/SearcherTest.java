/*

This software is OSI Certified Open Source Software.
OSI Certified is a certification mark of the Open Source Initiative.

The license (Mozilla version 1.0) can be read at the MMBase site.
See http://www.MMBase.org/license

*/
package org.mmbase.module.lucene;

import org.apache.lucene.analysis.WhitespaceAnalyzer;
import org.apache.lucene.document.*;
import org.apache.lucene.index.*;
import org.apache.lucene.search.*;
import org.apache.lucene.store.*;

import static org.junit.Assert.*;
import org.junit.*;

/**
 * @author Michiel Meeuwissen
 */
public class SearcherTest {

    private static Directory directory;
    private static IndexSearcher searcher;

    @BeforeClass
    public static void index() throws Exception {
        directory = new RAMDirectory();
        IndexWriter writer = new IndexWriter(directory, new WhitespaceAnalyzer(), true, IndexWriter.MaxFieldLength.UNLIMITED);
        for (int i = 0; i < 250; i++) {
            Document doc = new Document();
            doc.add(new Field("number", "" + (1000 + i), Field.Store.YES, Field.Index.NOT_ANALYZED));
            doc.add(new Field("builder", "mediafragments", Field.Store.YES, Field.Index.NOT_ANALYZED));
            doc.add(new Field("title", "title " + i + (i % 2 == 0 ? " even" : " odd"), Field.Store.YES, Field.Index.ANALYZED));
            doc.add(new Field("sort", String.format("%05d", i), Field.Store.NO, Field.Index.NOT_ANALYZED));
            writer.addDocument(doc);
        }
        writer.close();
        searcher = new IndexSearcher(directory);
    }

    @AfterClass
    public static void close() throws Exception {
        searcher.close();
    }

    @Test
    public void topDocs() throws Exception {
        Query query = new TermQuery(new Term("title", "even"));
        TopDocs top = Searcher.topDocs(searcher, query, null, null, 10);
        assertEquals(125, top.totalHits);
        assertEquals(10, top.scoreDocs.length);

        // only the total is needed for searchSize
        assertEquals(125, Searcher.topDocs(searcher, query, null, null, 1).totalHits);
        assertEquals(125, Searcher.topDocs(searcher, query, null, null, 0).totalHits);

        // sorted, as Searcher.getSort makes it
        TopDocs sorted = Searcher.topDocs(searcher, query, null, Searcher.getSort("REVERSE:STRING:sort"), 3);
        assertEquals(125, sorted.totalHits);
        assertEquals("1248", searcher.doc(sorted.scoreDocs[0].doc).get("number"));
        assertEquals("1246", searcher.doc(sorted.scoreDocs[1].doc).get("number"));
    }

    @Test
    public void reopen() throws Exception {
        Directory dir = new RAMDirectory();
        IndexWriter writer = new IndexWriter(dir, new WhitespaceAnalyzer(), true, IndexWriter.MaxFieldLength.UNLIMITED);
        Document doc = new Document();
        doc.add(new Field("number", "1", Field.Store.YES, Field.Index.NOT_ANALYZED));
        writer.addDocument(doc);
        writer.commit();
        IndexSearcher s = Searcher.openSearcher(dir);
        assertTrue(s.getIndexReader().isCurrent());
        assertEquals(1, s.getIndexReader().numDocs());

        doc = new Document();
        doc.add(new Field("number", "2", Field.Store.YES, Field.Index.NOT_ANALYZED));
        writer.addDocument(doc);
        writer.close();
        assertFalse(s.getIndexReader().isCurrent());

        IndexReader reopened = s.getIndexReader().reopen();
        assertNotSame(s.getIndexReader(), reopened);
        assertEquals(2, reopened.numDocs());
        // the old one can be closed, the new one keeps working
        Searcher.closeSearcher(s);
        IndexSearcher s2 = new IndexSearcher(reopened);
        assertEquals(2, Searcher.topDocs(s2, new MatchAllDocsQuery(), null, null, 10).totalHits);
        Searcher.closeSearcher(s2);
    }

    @Test
    public void nodeFields() throws Exception {
        TopDocs top = Searcher.topDocs(searcher, new TermQuery(new Term("title", "odd")), null, Searcher.getSort("STRING:sort"), 1);
        Document doc = searcher.doc(top.scoreDocs[0].doc, Searcher.NODE_FIELDS);
        assertEquals("1001", doc.get("number"));
        assertEquals("mediafragments", doc.get("builder"));
        Fieldable title = doc.getFieldable("title");
        assertTrue(title.isLazy());
        // still available when asked for
        assertEquals("title 1 odd", title.stringValue());
    }
}
