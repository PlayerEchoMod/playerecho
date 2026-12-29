package io.github.noncontextual.playerecho.brain.core;

import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.file.FileSystemNotFoundException;
import java.nio.file.FileSystems;
import java.nio.file.Path;
import java.util.Map;

/** ROSTER1226 */
public final class BundledData {
    public static final String DEFAULTS = "defaults.json";

    private BundledData() {}

    public static synchronized Path root() throws IOException {
        URL url = BundledData.class.getResource("/fakesoldiers/" + DEFAULTS);
        if (url == null) throw new IOException("/fakesoldiers/" + DEFAULTS + " not on classpath");
        try {
            URI uri = url.toURI();
            Path anchor;
            if (uri.getScheme().equals("jar")) {
                try {
                    anchor = FileSystems.getFileSystem(uri).provider().getPath(uri);
                } catch (FileSystemNotFoundException e) {
                    anchor = FileSystems.newFileSystem(uri, Map.of()).provider().getPath(uri);
                }
            } else anchor = Path.of(uri);
            return anchor.getParent();
        } catch (URISyntaxException e) {
            throw new IOException(e);
        }
    }
}
