package com.graphimpact.git;

import com.graphimpact.exception.GitOperationException;
import com.graphimpact.exception.InvalidRepositoryException;
import org.eclipse.jgit.api.Git;
import org.eclipse.jgit.diff.DiffEntry;
import org.eclipse.jgit.diff.DiffFormatter;
import org.eclipse.jgit.diff.RawTextComparator;
import org.eclipse.jgit.lib.Constants;
import org.eclipse.jgit.lib.ObjectId;
import org.eclipse.jgit.lib.ObjectLoader;
import org.eclipse.jgit.lib.ObjectReader;
import org.eclipse.jgit.lib.Ref;
import org.eclipse.jgit.lib.Repository;
import org.eclipse.jgit.revwalk.RevCommit;
import org.eclipse.jgit.revwalk.RevTree;
import org.eclipse.jgit.revwalk.RevWalk;
import org.eclipse.jgit.treewalk.AbstractTreeIterator;
import org.eclipse.jgit.treewalk.CanonicalTreeParser;
import org.eclipse.jgit.treewalk.EmptyTreeIterator;
import org.eclipse.jgit.treewalk.TreeWalk;
import org.eclipse.jgit.treewalk.filter.PathSuffixFilter;
import org.eclipse.jgit.util.io.DisabledOutputStream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * All Git access goes through this service (JGit). Files are always read from the object database at a given
 * commit, never from the working tree, so analysis is reproducible and never disturbs the user's checkout.
 */
@Service
public class GitAnalysisService {
    private static final Logger log = LoggerFactory.getLogger(GitAnalysisService.class);
    private static final String JAVA_SUFFIX = ".java";

    /** Opens and validates a repository. Caller must close the returned Git instance. */
    public Git open(String path) {
        if (path == null || path.isBlank()) {
            throw new InvalidRepositoryException("Repository path must not be empty");
        }
        File dir = new File(path);
        if (!dir.exists()) {
            throw new InvalidRepositoryException("Repository path does not exist: " + path);
        }
        if (!dir.isDirectory()) {
            throw new InvalidRepositoryException("Repository path is not a directory: " + path);
        }
        try {
            Git git = Git.open(dir);
            if (git.getRepository().resolve(Constants.HEAD) == null) {
                git.close();
                throw new InvalidRepositoryException("Repository has no commits (HEAD cannot be resolved): " + path);
            }
            return git;
        } catch (org.eclipse.jgit.errors.RepositoryNotFoundException e) {
            throw new InvalidRepositoryException("Not a Git repository: " + path, e);
        } catch (IOException e) {
            throw new InvalidRepositoryException("Cannot open Git repository at " + path + ": " + e.getMessage(), e);
        }
    }

    /** Validates the path and returns the canonical absolute path of the work tree (or bare dir). */
    public String validate(String path) {
        try (Git git = open(path)) {
            Repository repo = git.getRepository();
            File root = repo.isBare() ? repo.getDirectory() : repo.getWorkTree();
            return root.getCanonicalPath();
        } catch (IOException e) {
            throw new InvalidRepositoryException("Cannot resolve repository path: " + e.getMessage(), e);
        }
    }

    /** Resolves any revision string (sha, short sha, branch, tag, HEAD~2) to a full commit sha. */
    public String resolveCommit(String repoPath, String revision) {
        try (Git git = open(repoPath)) {
            return resolve(git.getRepository(), revision).getName();
        }
    }

    ObjectId resolve(Repository repo, String revision) {
        if (revision == null || revision.isBlank()) {
            throw new GitOperationException("Revision must not be empty");
        }
        try {
            ObjectId id = repo.resolve(revision + "^{commit}");
            if (id == null) {
                throw new GitOperationException("Unknown revision: " + revision);
            }
            return id;
        } catch (IOException | RuntimeException e) {
            if (e instanceof GitOperationException g) {
                throw g;
            }
            throw new GitOperationException("Cannot resolve revision '" + revision + "': " + e.getMessage(), e);
        }
    }

    public List<CommitInfo> listCommits(String repoPath, String fromRevision, int limit) {
        try (Git git = open(repoPath); RevWalk walk = new RevWalk(git.getRepository())) {
            walk.markStart(walk.parseCommit(resolve(git.getRepository(), fromRevision == null ? Constants.HEAD : fromRevision)));
            List<CommitInfo> out = new ArrayList<>();
            for (RevCommit c : walk) {
                out.add(toInfo(c));
                if (out.size() >= limit) {
                    break;
                }
            }
            return out;
        } catch (IOException e) {
            throw new GitOperationException("Cannot list commits: " + e.getMessage(), e);
        }
    }

    public List<String> listBranches(String repoPath) {
        try (Git git = open(repoPath)) {
            List<String> names = new ArrayList<>();
            for (Ref r : git.getRepository().getRefDatabase().getRefsByPrefix(Constants.R_HEADS)) {
                names.add(Repository.shortenRefName(r.getName()));
            }
            return names;
        } catch (IOException e) {
            throw new GitOperationException("Cannot list branches: " + e.getMessage(), e);
        }
    }

    public CommitInfo commitInfo(String repoPath, String revision) {
        try (Git git = open(repoPath); RevWalk walk = new RevWalk(git.getRepository())) {
            return toInfo(walk.parseCommit(resolve(git.getRepository(), revision)));
        } catch (IOException e) {
            throw new GitOperationException("Cannot read commit " + revision + ": " + e.getMessage(), e);
        }
    }

    /**
     * First-parent history ending at {@code toRevision}, newest first, at most {@code max} commits.
     * Commits reachable from {@code stopAtExclusive} (if given) are excluded.
     */
    public List<CommitInfo> firstParentHistory(String repoPath, String toRevision, String stopAtExclusive, int max) {
        try (Git git = open(repoPath); RevWalk walk = new RevWalk(git.getRepository())) {
            Repository repo = git.getRepository();
            walk.setFirstParent(true);
            walk.markStart(walk.parseCommit(resolve(repo, toRevision)));
            if (stopAtExclusive != null && !stopAtExclusive.isBlank()) {
                walk.markUninteresting(walk.parseCommit(resolve(repo, stopAtExclusive)));
            }
            List<CommitInfo> out = new ArrayList<>();
            for (RevCommit c : walk) {
                out.add(toInfo(c));
                if (out.size() >= max) {
                    break;
                }
            }
            return out;
        } catch (IOException e) {
            throw new GitOperationException("Cannot walk history: " + e.getMessage(), e);
        }
    }

    /**
     * Java file changes between two commits (base may be null = empty tree), with rename detection.
     */
    public List<FileChange> diffJavaFiles(String repoPath, String baseRevision, String targetRevision) {
        try (Git git = open(repoPath)) {
            Repository repo = git.getRepository();
            ObjectId target = resolve(repo, targetRevision);
            ObjectId base = baseRevision == null ? null : resolve(repo, baseRevision);
            return diff(repo, base, target);
        }
    }

    /** Changes introduced by a commit relative to its first parent (root commit: relative to empty tree). */
    public List<FileChange> commitChanges(String repoPath, String sha) {
        try (Git git = open(repoPath); RevWalk walk = new RevWalk(git.getRepository())) {
            RevCommit c = walk.parseCommit(resolve(git.getRepository(), sha));
            ObjectId parent = c.getParentCount() > 0 ? c.getParent(0).getId() : null;
            return diff(git.getRepository(), parent, c.getId());
        } catch (IOException e) {
            throw new GitOperationException("Cannot diff commit " + sha + ": " + e.getMessage(), e);
        }
    }

    private List<FileChange> diff(Repository repo, ObjectId base, ObjectId target) {
        try (RevWalk walk = new RevWalk(repo); ObjectReader reader = repo.newObjectReader();
             DiffFormatter df = new DiffFormatter(DisabledOutputStream.INSTANCE)) {
            AbstractTreeIterator oldTree = base == null ? new EmptyTreeIterator() : treeParser(reader, walk.parseCommit(base).getTree());
            AbstractTreeIterator newTree = treeParser(reader, walk.parseCommit(target).getTree());
            df.setRepository(repo);
            df.setDiffComparator(RawTextComparator.DEFAULT);
            df.setDetectRenames(true);
            df.setPathFilter(PathSuffixFilter.create(JAVA_SUFFIX));
            List<FileChange> changes = new ArrayList<>();
            for (DiffEntry e : df.scan(oldTree, newTree)) {
                FileChange fc = switch (e.getChangeType()) {
                    case ADD -> new FileChange(FileChangeType.ADDED, null, e.getNewPath());
                    case DELETE -> new FileChange(FileChangeType.DELETED, e.getOldPath(), null);
                    case MODIFY -> new FileChange(FileChangeType.MODIFIED, e.getOldPath(), e.getNewPath());
                    case RENAME -> new FileChange(FileChangeType.RENAMED, e.getOldPath(), e.getNewPath());
                    case COPY -> new FileChange(FileChangeType.COPIED, e.getOldPath(), e.getNewPath());
                };
                if (isJava(fc.oldPath()) || isJava(fc.newPath())) {
                    changes.add(fc);
                }
            }
            return changes;
        } catch (IOException e) {
            throw new GitOperationException("Cannot compute diff: " + e.getMessage(), e);
        }
    }

    private static boolean isJava(String p) {
        return p != null && p.endsWith(JAVA_SUFFIX);
    }

    private static CanonicalTreeParser treeParser(ObjectReader reader, RevTree tree) throws IOException {
        CanonicalTreeParser p = new CanonicalTreeParser();
        p.reset(reader, tree.getId());
        return p;
    }

    /** Content of a file at a commit, or null if the file does not exist there. */
    public String readFile(String repoPath, String revision, String path) {
        if (path == null) {
            return null;
        }
        try (Git git = open(repoPath); RevWalk walk = new RevWalk(git.getRepository())) {
            Repository repo = git.getRepository();
            RevCommit c = walk.parseCommit(resolve(repo, revision));
            try (TreeWalk tw = TreeWalk.forPath(repo, path, c.getTree())) {
                if (tw == null) {
                    return null;
                }
                ObjectLoader loader = repo.open(tw.getObjectId(0));
                return new String(loader.getBytes(), StandardCharsets.UTF_8);
            }
        } catch (IOException e) {
            throw new GitOperationException("Cannot read " + path + " at " + revision + ": " + e.getMessage(), e);
        }
    }

    /** Reads several files at one commit in a single repository session (path -> content, missing = absent). */
    public Map<String, String> readFiles(String repoPath, String revision, List<String> paths) {
        Map<String, String> out = new LinkedHashMap<>();
        try (Git git = open(repoPath); RevWalk walk = new RevWalk(git.getRepository())) {
            Repository repo = git.getRepository();
            RevCommit c = walk.parseCommit(resolve(repo, revision));
            for (String path : paths) {
                if (path == null) {
                    continue;
                }
                try (TreeWalk tw = TreeWalk.forPath(repo, path, c.getTree())) {
                    if (tw != null) {
                        out.put(path, new String(repo.open(tw.getObjectId(0)).getBytes(), StandardCharsets.UTF_8));
                    }
                }
            }
            return out;
        } catch (IOException e) {
            throw new GitOperationException("Cannot read files at " + revision + ": " + e.getMessage(), e);
        }
    }

    /** All Java files at a commit with their contents. */
    public Map<String, String> readAllJavaFiles(String repoPath, String revision) {
        Map<String, String> out = new LinkedHashMap<>();
        try (Git git = open(repoPath); RevWalk walk = new RevWalk(git.getRepository())) {
            Repository repo = git.getRepository();
            RevCommit c = walk.parseCommit(resolve(repo, revision));
            try (TreeWalk tw = new TreeWalk(repo)) {
                tw.addTree(c.getTree());
                tw.setRecursive(true);
                tw.setFilter(PathSuffixFilter.create(JAVA_SUFFIX));
                while (tw.next()) {
                    out.put(tw.getPathString(), new String(repo.open(tw.getObjectId(0)).getBytes(), StandardCharsets.UTF_8));
                }
            }
            log.debug("Read {} Java files at {}", out.size(), revision);
            return out;
        } catch (IOException e) {
            throw new GitOperationException("Cannot read tree at " + revision + ": " + e.getMessage(), e);
        }
    }

    public int countJavaFiles(String repoPath, String revision) {
        try (Git git = open(repoPath); RevWalk walk = new RevWalk(git.getRepository()); TreeWalk tw = new TreeWalk(git.getRepository())) {
            tw.addTree(walk.parseCommit(resolve(git.getRepository(), revision)).getTree());
            tw.setRecursive(true);
            tw.setFilter(PathSuffixFilter.create(JAVA_SUFFIX));
            int n = 0;
            while (tw.next()) {
                n++;
            }
            return n;
        } catch (IOException e) {
            throw new GitOperationException("Cannot count files: " + e.getMessage(), e);
        }
    }

    private static CommitInfo toInfo(RevCommit c) {
        return new CommitInfo(c.getName(), c.getName().substring(0, 8), c.getFullMessage().trim(),
                c.getAuthorIdent().getName(), c.getCommitTime(),
                Arrays.stream(c.getParents()).map(RevCommit::getName).toList());
    }
}
