package com.graphimpact.graph;

import com.graphimpact.config.GraphImpactProperties;
import com.graphimpact.exception.AnalysisException;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Materialised source snapshot of the indexed commit, one per graph namespace. The symbol solver needs a source
 * tree on disk; instead of checking out the repository (which would touch the user's work tree), GraphImpact writes
 * the Java files of the indexed commit into its own workspace and updates only changed files on incremental updates.
 */
@Component
public class SnapshotWorkspace {
    private static final Pattern PACKAGE = Pattern.compile("^\\s*package\\s+([\\w.]+)\\s*;", Pattern.MULTILINE);

    private final GraphImpactProperties properties;

    public SnapshotWorkspace(GraphImpactProperties properties) {
        this.properties = properties;
    }

    public Path root(String namespace) {
        return Path.of(properties.getWorkspaceDir()).resolve(namespace).resolve("snapshot").toAbsolutePath().normalize();
    }

    public boolean exists(String namespace) {
        return Files.isDirectory(root(namespace));
    }

    public void reset(String namespace, Map<String, String> files) {
        delete(namespace);
        apply(namespace, files, Set.of());
    }

    public void apply(String namespace, Map<String, String> writes, Collection<String> deletes) {
        Path root = root(namespace);
        try {
            Files.createDirectories(root);
            for (String rel : deletes) {
                Files.deleteIfExists(safe(root, rel));
            }
            for (Map.Entry<String, String> e : writes.entrySet()) {
                Path p = safe(root, e.getKey());
                Files.createDirectories(p.getParent());
                Files.writeString(p, e.getValue(), StandardCharsets.UTF_8);
            }
        } catch (IOException e) {
            throw new AnalysisException("Cannot update snapshot workspace " + root + ": " + e.getMessage(), e);
        }
    }

    public void delete(String namespace) {
        Path dir = root(namespace).getParent();
        if (!Files.exists(dir)) {
            return;
        }
        try (Stream<Path> walk = Files.walk(dir)) {
            walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
        } catch (IOException e) {
            throw new AnalysisException("Cannot delete workspace " + dir + ": " + e.getMessage(), e);
        }
    }

    private static Path safe(Path root, String rel) {
        Path p = root.resolve(rel).normalize();
        if (!p.startsWith(root)) {
            throw new AnalysisException("Refusing to write outside the workspace: " + rel);
        }
        return p;
    }

    /** Source roots (relative directories) implied by the package declarations of the given files. */
    public static Set<String> sourceRoots(Map<String, String> files) {
        Set<String> roots = new LinkedHashSet<>();
        files.forEach((path, content) -> roots.add(sourceRootOf(path, content)));
        return roots;
    }

    static String sourceRootOf(String path, String content) {
        String dir = path.contains("/") ? path.substring(0, path.lastIndexOf('/')) : "";
        Matcher m = PACKAGE.matcher(content);
        if (!m.find()) {
            return dir.isEmpty() ? "." : dir;
        }
        String pkgPath = m.group(1).replace('.', '/');
        if (dir.equals(pkgPath)) {
            return ".";
        }
        if (dir.endsWith("/" + pkgPath)) {
            return dir.substring(0, dir.length() - pkgPath.length() - 1);
        }
        return dir.isEmpty() ? "." : dir; // package does not match directory layout
    }
}
