package com.graphimpact.support;

import org.eclipse.jgit.api.Git;
import org.eclipse.jgit.lib.PersonIdent;
import org.eclipse.jgit.revwalk.RevCommit;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.TimeZone;
import java.util.stream.Stream;

/**
 * Builds the bundled ShopApp sample repository (sample-repo/steps) with JGit, exactly like
 * scripts/create-sample-repo.sh does, so tests run against the same history users see.
 */
public final class SampleRepositoryBuilder {
    private SampleRepositoryBuilder() {
    }

    public record SampleRepo(Path path, List<String> commits) {
        /** 1-based commit number as listed in sample-repo/steps. */
        public String commit(int number) {
            return commits.get(number - 1);
        }
    }

    public static Path stepsDir() {
        for (String candidate : List.of("../sample-repo/steps", "sample-repo/steps")) {
            Path p = Path.of(candidate).toAbsolutePath().normalize();
            if (Files.isDirectory(p)) {
                return p;
            }
        }
        throw new IllegalStateException("sample-repo/steps not found (run tests from the backend directory)");
    }

    public static SampleRepo build(Path target) throws Exception {
        return build(target, Integer.MAX_VALUE);
    }

    public static SampleRepo build(Path target, int maxSteps) throws Exception {
        List<Path> steps;
        try (Stream<Path> s = Files.list(stepsDir())) {
            steps = s.filter(Files::isDirectory).sorted().toList();
        }
        List<String> commits = new ArrayList<>();
        try (Git git = Git.init().setDirectory(target.toFile()).setInitialBranch("main").call()) {
            // repository-local settings override a global gpg.format=ssh / commit.gpgsign that JGit cannot handle
            var config = git.getRepository().getConfig();
            config.setString("gpg", null, "format", "openpgp");
            config.setBoolean("commit", null, "gpgsign", false);
            config.save();
            int n = 0;
            for (Path step : steps) {
                if (n >= maxSteps) {
                    break;
                }
                n++;
                Path delete = step.resolve("DELETE");
                if (Files.exists(delete)) {
                    for (String rel : Files.readAllLines(delete)) {
                        if (!rel.isBlank()) {
                            Files.deleteIfExists(target.resolve(rel.trim()));
                            git.rm().addFilepattern(rel.trim()).call();
                        }
                    }
                }
                Path files = step.resolve("files");
                if (Files.isDirectory(files)) {
                    copy(files, target);
                }
                git.add().addFilepattern(".").call();
                PersonIdent who = new PersonIdent("ShopApp Developer", "dev@shopapp.example",
                        new Date(1767600000000L + n * 86_400_000L), TimeZone.getTimeZone("Asia/Kolkata"));
                String message = Files.readString(step.resolve("MESSAGE")).trim();
                RevCommit c = git.commit().setMessage(message).setAuthor(who).setCommitter(who).setSign(false).call();
                commits.add(c.getName());
            }
        }
        return new SampleRepo(target, commits);
    }

    private static void copy(Path from, Path to) throws IOException {
        try (Stream<Path> walk = Files.walk(from)) {
            for (Path p : walk.toList()) {
                Path dest = to.resolve(from.relativize(p).toString());
                if (Files.isDirectory(p)) {
                    Files.createDirectories(dest);
                } else {
                    Files.createDirectories(dest.getParent());
                    Files.copy(p, dest, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                }
            }
        }
    }
}
