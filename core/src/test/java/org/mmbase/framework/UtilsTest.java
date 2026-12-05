package org.mmbase.framework;

import java.io.*;
import java.net.URL;
import javax.xml.transform.TransformerException;
import junit.framework.TestCase;
import org.junit.Ignore;
import org.mmbase.util.functions.Parameters;

@Ignore
public class UtilsTest extends TestCase {

    /**
     * Transforms a small taglib xml with applications/share/xslt/xml2block.xslt (relative to core, where the tests run)
     */
    public void testXslTransform() throws IOException, TransformerException {
        File xslt = new File("../applications/share/xslt/xml2block.xslt");
        if (! xslt.exists()) {
            System.out.println("Skipped, not found " + xslt.getAbsolutePath());
            return;
        }
        File xml = File.createTempFile("taglib", ".xml");
        try {
            Writer w = new OutputStreamWriter(new FileOutputStream(xml), "UTF-8");
            w.write("<taglib><info>Test taglib</info></taglib>");
            w.close();
            URL url = xml.toURI().toURL();
            StringWriter writer = new StringWriter();
            InputStream inputStream = url.openStream();
            try {
                Utils.xslTransform(Parameters.VOID,
                    url,
                    inputStream,
                    writer,
                    xslt.toURI().toURL()
                );
            } finally {
                inputStream.close();
            }
            assertTrue(writer.toString(), writer.toString().startsWith("<div"));
        } finally {
            xml.delete();
        }
    }
}
