package com.graphimpact.impact;

import com.graphimpact.common.MethodIds;
import com.graphimpact.git.FileChange;
import com.graphimpact.git.GitAnalysisService;
import com.graphimpact.model.FileChangeSummary;
import com.graphimpact.model.MethodChange;
import com.graphimpact.model.MethodDiffResult;
import com.graphimpact.source.ParsedClass;
import com.graphimpact.source.ParsedFile;
import com.graphimpact.source.ParsedMethod;
import com.graphimpact.source.SourceAnalysisService;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Computes method-level changes between two commits by parsing the old and new version of every changed Java file
 * and comparing normalised method hashes (comments and formatting are ignored). Methods are matched globally by
 * identity, so moving a class to another file is not reported as delete + add.
 */
@Service
public class MethodDiffService {
    private final GitAnalysisService git;
    private final SourceAnalysisService sourceAnalysis;

    public MethodDiffService(GitAnalysisService git, SourceAnalysisService sourceAnalysis) {
        this.git = git;
        this.sourceAnalysis = sourceAnalysis;
    }

    public MethodDiffResult diff(String repoPath, String baseCommit, String targetCommit) {
        List<FileChange> changes = git.diffJavaFiles(repoPath, baseCommit, targetCommit);
        return diff(repoPath, baseCommit, targetCommit, changes);
    }

    public MethodDiffResult diff(String repoPath, String baseCommit, String targetCommit, List<FileChange> changes) {
        List<String> oldPaths = changes.stream().map(FileChange::oldPath).filter(Objects::nonNull).toList();
        List<String> newPaths = changes.stream().map(FileChange::newPath).filter(Objects::nonNull).toList();
        Map<String, String> oldContents = baseCommit == null || oldPaths.isEmpty() ? Map.of() : git.readFiles(repoPath, baseCommit, oldPaths);
        Map<String, String> newContents = newPaths.isEmpty() ? Map.of() : git.readFiles(repoPath, targetCommit, newPaths);
        return diffContents(baseCommit, targetCommit, changes, oldContents, newContents);
    }

    /** Pure function over file contents (unit-testable without Git). */
    public MethodDiffResult diffContents(String baseCommit, String targetCommit, List<FileChange> changes,
                                         Map<String, String> oldContents, Map<String, String> newContents) {
        Map<String, ParsedMethod> oldMethods = new LinkedHashMap<>();
        Map<String, ParsedMethod> newMethods = new LinkedHashMap<>();
        Map<String, String> newMethodFile = new HashMap<>();
        Map<String, String> oldMethodFile = new HashMap<>();
        Map<String, ParsedClass> oldClasses = new HashMap<>();
        Map<String, ParsedClass> newClasses = new HashMap<>();
        Map<String, ParsedFile> oldParsed = new HashMap<>();
        Map<String, ParsedFile> newParsed = new HashMap<>();
        Set<String> testCodeIds = new HashSet<>();

        for (FileChange c : changes) {
            if (c.oldPath() != null && oldContents.containsKey(c.oldPath())) {
                ParsedFile pf = sourceAnalysis.parse(c.oldPath(), oldContents.get(c.oldPath()));
                oldParsed.put(c.oldPath(), pf);
                pf.methods().forEach(m -> {
                    if (pf.testFile()) {
                        testCodeIds.add(m.id());
                    }
                    oldMethods.putIfAbsent(m.id(), m);
                    oldMethodFile.putIfAbsent(m.id(), c.oldPath());
                });
                pf.classes().forEach(k -> oldClasses.put(k.fqn(), k));
            }
            if (c.newPath() != null && newContents.containsKey(c.newPath())) {
                ParsedFile pf = sourceAnalysis.parse(c.newPath(), newContents.get(c.newPath()));
                newParsed.put(c.newPath(), pf);
                pf.methods().forEach(m -> {
                    if (pf.testFile()) {
                        testCodeIds.add(m.id());
                    }
                    newMethods.putIfAbsent(m.id(), m);
                    newMethodFile.putIfAbsent(m.id(), c.newPath());
                });
                pf.classes().forEach(k -> newClasses.put(k.fqn(), k));
            }
        }

        List<MethodChange> out = new ArrayList<>();
        Map<String, int[]> perFile = new HashMap<>(); // path -> [added, modified, deleted]
        for (ParsedMethod m : newMethods.values()) {
            ParsedMethod old = oldMethods.get(m.id());
            String file = newMethodFile.get(m.id());
            if (old == null) {
                out.add(change(m, "ADDED", file, "New method", null, testCodeIds));
                perFile.computeIfAbsent(file, k -> new int[3])[0]++;
            } else if (!old.bodyHash().equals(m.bodyHash())) {
                out.add(change(m, "MODIFIED", file, "Method body or declaration changed", null, testCodeIds));
                perFile.computeIfAbsent(file, k -> new int[3])[1]++;
            }
        }
        for (ParsedMethod m : oldMethods.values()) {
            if (!newMethods.containsKey(m.id())) {
                String file = oldMethodFile.get(m.id());
                out.add(change(m, "DELETED", file, "Method removed", null, testCodeIds));
                perFile.computeIfAbsent(file, k -> new int[3])[2]++;
            }
        }
        linkSignatureChanges(out);

        // class-level (non-method) changes: fields, constants, enum constants, initialisers
        Map<String, List<String>> changedMembersByFile = new HashMap<>();
        Set<String> alreadyChanged = new HashSet<>();
        out.forEach(c -> alreadyChanged.add(c.id()));
        for (ParsedClass nc : newClasses.values()) {
            ParsedClass oc = oldClasses.get(nc.fqn());
            if (oc == null) {
                continue;
            }
            Set<String> changedMembers = new LinkedHashSet<>();
            nc.memberHashes().forEach((k, h) -> {
                if (!h.equals(oc.memberHashes().get(k))) {
                    changedMembers.add(k);
                }
            });
            oc.memberHashes().keySet().stream().filter(k -> !nc.memberHashes().containsKey(k)).forEach(changedMembers::add);
            if (changedMembers.isEmpty()) {
                continue;
            }
            String file = newMethodFile.values().stream().findFirst().orElse(null);
            for (Map.Entry<String, ParsedFile> e : newParsed.entrySet()) {
                if (e.getValue().classes().stream().anyMatch(k -> k.fqn().equals(nc.fqn()))) {
                    file = e.getKey();
                }
            }
            changedMembersByFile.computeIfAbsent(file, k -> new ArrayList<>()).addAll(changedMembers.stream().map(x -> nc.simpleName() + "." + x).toList());
            boolean initializerChanged = changedMembers.stream().anyMatch(k -> k.startsWith("<initializer"));
            for (ParsedMethod m : newMethods.values()) {
                if (!m.classFqn().equals(nc.fqn()) || alreadyChanged.contains(m.id())) {
                    continue;
                }
                List<String> used = changedMembers.stream().filter(m.referencedNames()::contains).toList();
                boolean ctorAffected = m.constructor() && initializerChanged;
                if (!used.isEmpty() || ctorAffected) {
                    String detail = !used.isEmpty() ? "Uses changed member(s) " + String.join(", ", used)
                            : "Instance initializer of the class changed";
                    out.add(change(m, "FIELD_DEPENDENCY", file, detail, null, testCodeIds));
                    alreadyChanged.add(m.id());
                }
            }
        }
        List<FileChangeSummary> files = new ArrayList<>();
        for (FileChange c : changes) {
            String key = c.newPath() != null ? c.newPath() : c.oldPath();
            int[] counts = new int[3];
            for (String p : new String[]{c.newPath(), c.oldPath()}) {
                if (p != null && perFile.containsKey(p)) {
                    int[] x = perFile.get(p);
                    counts[0] += x[0];
                    counts[1] += x[1];
                    counts[2] += x[2];
                }
            }
            if (c.newPath() != null && c.oldPath() != null && c.newPath().equals(c.oldPath())) {
                counts = perFile.getOrDefault(key, new int[3]);
            }
            ParsedFile np = c.newPath() == null ? null : newParsed.get(c.newPath());
            ParsedFile op = c.oldPath() == null ? null : oldParsed.get(c.oldPath());
            boolean test = (np != null && np.testFile()) || (op != null && op.testFile()) || SourceAnalysisService.isTestPath(key);
            List<String> problems = np == null ? List.of() : np.problems().stream().map(p -> p.split("\n")[0]).limit(3).toList();
            files.add(new FileChangeSummary(c.type().name(), c.oldPath(), c.newPath(), test, counts[0], counts[1], counts[2],
                    changedMembersByFile.getOrDefault(key, List.of()), problems));
        }
        return new MethodDiffResult(baseCommit, targetCommit, files, out);
    }

    private static void linkSignatureChanges(List<MethodChange> changes) {
        for (int i = 0; i < changes.size(); i++) {
            MethodChange a = changes.get(i);
            if (!"ADDED".equals(a.changeType())) {
                continue;
            }
            for (int j = 0; j < changes.size(); j++) {
                MethodChange d = changes.get(j);
                if ("DELETED".equals(d.changeType()) && d.relatedId() == null && d.classFqn().equals(a.classFqn())
                        && MethodIds.nameOf(d.id()).equals(MethodIds.nameOf(a.id()))) {
                    changes.set(i, withRelated(a, d.id(), "Likely signature change of " + MethodIds.shortLabel(d.id())));
                    changes.set(j, withRelated(d, a.id(), "Likely replaced by " + MethodIds.shortLabel(a.id())));
                    break;
                }
            }
        }
    }

    private static MethodChange withRelated(MethodChange c, String related, String detail) {
        return new MethodChange(c.id(), c.label(), c.changeType(), c.classFqn(), c.filePath(), c.startLine(), c.endLine(),
                c.complexity(), c.testMethod(), detail, related);
    }

    private static MethodChange change(ParsedMethod m, String type, String file, String detail, String related, Set<String> testCode) {
        return new MethodChange(m.id(), MethodIds.shortLabel(m.id()), type, m.classFqn(), file, m.startLine(), m.endLine(),
                m.complexity(), m.testMethod() || testCode.contains(m.id()), detail, related);
    }
}
