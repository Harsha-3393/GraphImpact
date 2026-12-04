package com.graphimpact.unit;

import com.graphimpact.exception.GitOperationException;
import com.graphimpact.exception.InvalidRepositoryException;
import com.graphimpact.git.CommitInfo;
import com.graphimpact.git.FileChange;
import com.graphimpact.git.FileChangeType;
import com.graphimpact.git.GitAnalysisService;
import com.graphimpact.support.SampleRepositoryBuilder;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GitAnalysisServiceTest {
    @TempDir
    static Path tmp;
    static SampleRepositoryBuilder.SampleRepo repo;
    final GitAnalysisService git = new GitAnalysisService();

    @BeforeAll
    static void build() throws Exception {
        repo = SampleRepositoryBuilder.build(tmp.resolve("shopapp"));
    }

    @Test
    void listsHistoryNewestFirst() {
        List<CommitInfo> commits = git.listCommits(repo.path().toString(), "HEAD", 100);
        assertEquals(12, commits.size());
        assertEquals(repo.commit(12), commits.get(0).sha());
        assertTrue(commits.get(11).parents().isEmpty());
    }

    @Test
    void detectsRenamesAndDeletionsBetweenCommits() {
        List<FileChange> changes = git.diffJavaFiles(repo.path().toString(), repo.commit(5), repo.commit(6));
        assertTrue(changes.stream().anyMatch(c -> c.type() == FileChangeType.RENAMED
                && c.oldPath().endsWith("StripeGateway.java") && c.newPath().endsWith("CardPaymentGateway.java")), changes.toString());
        List<FileChange> initial = git.commitChanges(repo.path().toString(), repo.commit(1));
        assertTrue(initial.stream().allMatch(c -> c.type() == FileChangeType.ADDED));
        assertTrue(initial.stream().allMatch(c -> c.path().endsWith(".java")), "non-Java files are filtered");
    }

    @Test
    void readsFilesFromObjectDatabase() {
        String content = git.readFile(repo.path().toString(), repo.commit(1), "src/main/java/com/shop/payment/StripeGateway.java");
        assertTrue(content.contains("class StripeGateway"));
        assertNull(git.readFile(repo.path().toString(), repo.commit(12), "src/main/java/com/shop/payment/StripeGateway.java"));
        assertEquals(git.countJavaFiles(repo.path().toString(), "HEAD"), git.readAllJavaFiles(repo.path().toString(), "HEAD").size());
    }

    @Test
    void rejectsInvalidRepositoriesAndRevisions() throws Exception {
        assertThrows(InvalidRepositoryException.class, () -> git.validate(tmp.resolve("does-not-exist").toString()));
        Path plain = Files.createDirectories(tmp.resolve("plain-dir"));
        assertThrows(InvalidRepositoryException.class, () -> git.validate(plain.toString()));
        assertThrows(InvalidRepositoryException.class, () -> git.validate(" "));
        assertThrows(GitOperationException.class, () -> git.resolveCommit(repo.path().toString(), "no-such-branch"));
        assertEquals(repo.commit(12), git.resolveCommit(repo.path().toString(), "main"));
        assertEquals(repo.commit(11), git.resolveCommit(repo.path().toString(), "HEAD~1"));
    }
}
