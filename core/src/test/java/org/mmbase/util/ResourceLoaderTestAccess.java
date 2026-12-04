package org.mmbase.util;

import java.net.URL;

/**
 * Gives tests in other packages access to ResourceLoader's (protected) node URLs, without a database.
 */
public class ResourceLoaderTestAccess {
    public static URL nodeURL(String name) {
        return ResourceLoader.getConfigurationRoot().new NodeURLStreamHandler(0).openConnection(name).getURL();
    }
}
