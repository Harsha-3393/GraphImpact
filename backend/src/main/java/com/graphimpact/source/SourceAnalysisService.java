package com.graphimpact.source;

import com.github.javaparser.ParseResult;
import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.ImportDeclaration;
import com.github.javaparser.ast.Modifier;
import com.github.javaparser.ast.Node;
import com.github.javaparser.ast.body.AnnotationDeclaration;
import com.github.javaparser.ast.body.BodyDeclaration;
import com.github.javaparser.ast.body.CallableDeclaration;
import com.github.javaparser.ast.body.ClassOrInterfaceDeclaration;
import com.github.javaparser.ast.body.ConstructorDeclaration;
import com.github.javaparser.ast.body.EnumConstantDeclaration;
import com.github.javaparser.ast.body.EnumDeclaration;
import com.github.javaparser.ast.body.FieldDeclaration;
import com.github.javaparser.ast.body.InitializerDeclaration;
import com.github.javaparser.ast.body.MethodDeclaration;
import com.github.javaparser.ast.body.Parameter;
import com.github.javaparser.ast.body.TypeDeclaration;
import com.github.javaparser.ast.body.VariableDeclarator;
import com.github.javaparser.ast.comments.Comment;
import com.github.javaparser.ast.expr.AnnotationExpr;
import com.github.javaparser.ast.expr.BinaryExpr;
import com.github.javaparser.ast.expr.ConditionalExpr;
import com.github.javaparser.ast.expr.FieldAccessExpr;
import com.github.javaparser.ast.expr.MethodCallExpr;
import com.github.javaparser.ast.expr.NameExpr;
import com.github.javaparser.ast.expr.ObjectCreationExpr;
import com.github.javaparser.ast.stmt.CatchClause;
import com.github.javaparser.ast.stmt.DoStmt;
import com.github.javaparser.ast.stmt.ForEachStmt;
import com.github.javaparser.ast.stmt.ForStmt;
import com.github.javaparser.ast.stmt.IfStmt;
import com.github.javaparser.ast.stmt.SwitchEntry;
import com.github.javaparser.ast.stmt.WhileStmt;
import com.github.javaparser.ast.type.ClassOrInterfaceType;
import com.graphimpact.common.MethodIds;
import com.graphimpact.common.TypeNames;
import com.graphimpact.config.GraphImpactProperties;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Parse-only structural analysis of Java source (no symbol resolution). Fast and robust: used for method-level
 * diffs between commits, for history mining over hundreds of commits, and as the first stage of graph building.
 */
@Service
public class SourceAnalysisService {
    private final JavaParserFactory parserFactory;
    private final GraphImpactProperties.Analysis cfg;

    public SourceAnalysisService(JavaParserFactory parserFactory, GraphImpactProperties properties) {
        this.parserFactory = parserFactory;
        this.cfg = properties.getAnalysis();
    }

    public ParsedFile parse(String path, String content) {
        ParseResult<CompilationUnit> result = parserFactory.parser().parse(content);
        List<String> problems = new ArrayList<>();
        result.getProblems().forEach(p -> problems.add(p.getVerboseMessage()));
        CompilationUnit cu = result.getResult().orElse(null);
        if (cu == null) {
            return new ParsedFile(path, "", isTestPath(path), List.of(), List.of(), Set.of(), problems, hash(content));
        }
        return analyse(path, cu, problems, hash(content));
    }

    /** Analyses an already parsed compilation unit (possibly carrying a symbol resolver). */
    public ParsedFile analyse(String path, CompilationUnit cu, List<String> problems, String contentHash) {
        String pkg = cu.getPackageDeclaration().map(p -> p.getNameAsString()).orElse("");
        List<ParsedClass> classes = new ArrayList<>();
        List<ParsedMethod> methods = new ArrayList<>();
        boolean testPath = isTestPath(path);
        boolean anyTestAnnotation = false;

        for (TypeDeclaration<?> type : namedTypes(cu)) {
            String fqn = fqnOf(type, pkg);
            List<String> annotations = type.getAnnotations().stream().map(AnnotationExpr::getNameAsString).toList();
            boolean classEntry = annotations.stream().anyMatch(cfg.getEntryPointAnnotations()::contains)
                    || cfg.getEntryPointClassSuffixes().stream().anyMatch(s -> type.getNameAsString().endsWith(s));
            List<String> ext = new ArrayList<>();
            List<String> impl = new ArrayList<>();
            if (type instanceof ClassOrInterfaceDeclaration c) {
                c.getExtendedTypes().forEach(t -> ext.add(t.getNameAsString()));
                c.getImplementedTypes().forEach(t -> impl.add(t.getNameAsString()));
            } else if (type instanceof EnumDeclaration e) {
                e.getImplementedTypes().forEach(t -> impl.add(t.getNameAsString()));
            }
            classes.add(new ParsedClass(fqn, type.getNameAsString(), pkg, kindOf(type), line(type, true), line(type, false),
                    classEntry, annotations, ext, impl, memberHashes(type)));

            for (BodyDeclaration<?> member : type.getMembers()) {
                if (member instanceof CallableDeclaration<?> callable
                        && (member instanceof MethodDeclaration || member instanceof ConstructorDeclaration)) {
                    ParsedMethod m = method(callable, fqn, classEntry, testPath);
                    anyTestAnnotation |= m.testMethod();
                    methods.add(m);
                }
            }
        }
        boolean testFile = testPath || anyTestAnnotation;
        if (testFile && !testPath) {
            // a test-annotated file outside src/test: still mark its annotated methods only (already done)
        }
        return new ParsedFile(path, pkg, testFile, classes, methods, referencedTypes(cu), problems, contentHash);
    }

    /** Named, non-local, non-anonymous type declarations (top level and nested). */
    public static List<TypeDeclaration<?>> namedTypes(CompilationUnit cu) {
        List<TypeDeclaration<?>> out = new ArrayList<>();
        for (TypeDeclaration<?> t : cu.findAll(TypeDeclaration.class)) {
            if (t instanceof AnnotationDeclaration) {
                continue;
            }
            if (t.findAncestor(CallableDeclaration.class).isPresent() || t.findAncestor(ObjectCreationExpr.class).isPresent()) {
                continue; // local or anonymous
            }
            out.add(t);
        }
        return out;
    }

    public static String fqnOf(TypeDeclaration<?> type, String pkg) {
        return type.getFullyQualifiedName().orElseGet(() -> pkg.isEmpty() ? type.getNameAsString() : pkg + "." + type.getNameAsString());
    }

    private ParsedMethod method(CallableDeclaration<?> callable, String classFqn, boolean classEntry, boolean testPath) {
        boolean ctor = callable instanceof ConstructorDeclaration;
        String name = ctor ? MethodIds.CONSTRUCTOR : callable.getNameAsString();
        List<String> params = paramTypes(callable);
        String id = MethodIds.of(classFqn, name, params);
        List<String> ann = callable.getAnnotations().stream().map(AnnotationExpr::getNameAsString).toList();
        boolean test = ann.stream().anyMatch(cfg.getTestAnnotations()::contains);
        boolean isPublic = callable.hasModifier(Modifier.Keyword.PUBLIC);
        boolean isStatic = callable.hasModifier(Modifier.Keyword.STATIC);
        boolean isMain = !ctor && "main".equals(name) && isStatic && isPublic && params.equals(List.of("String[]"));
        boolean entry = !test && (isMain || ann.stream().anyMatch(cfg.getEntryPointAnnotations()::contains)
                || (classEntry && isPublic && !ctor && !testPath));
        boolean isAbstract = callable instanceof MethodDeclaration md && md.getBody().isEmpty();
        String visibility = isPublic ? "public" : callable.hasModifier(Modifier.Keyword.PROTECTED) ? "protected"
                : callable.hasModifier(Modifier.Keyword.PRIVATE) ? "private" : "package";
        Set<String> refs = new LinkedHashSet<>();
        callable.findAll(NameExpr.class).forEach(n -> refs.add(n.getNameAsString()));
        callable.findAll(FieldAccessExpr.class).forEach(f -> refs.add(f.getNameAsString()));
        String display = (ctor ? TypeNames.simpleClassName(classFqn) : name) + "(" + String.join(", ", params) + ")";
        return new ParsedMethod(id, classFqn, name, params, display, line(callable, true), line(callable, false),
                normalisedHash(callable), complexity(callable), ctor, isAbstract, isStatic, visibility, test, entry, refs);
    }

    public static List<String> paramTypes(CallableDeclaration<?> callable) {
        List<String> params = new ArrayList<>();
        for (Parameter p : callable.getParameters()) {
            String t = p.getType().asString() + (p.isVarArgs() ? "..." : "");
            params.add(TypeNames.simpleErasure(t));
        }
        return params;
    }

    /** McCabe cyclomatic complexity. */
    public static int complexity(Node n) {
        int c = 1;
        c += n.findAll(IfStmt.class).size();
        c += n.findAll(ForStmt.class).size();
        c += n.findAll(ForEachStmt.class).size();
        c += n.findAll(WhileStmt.class).size();
        c += n.findAll(DoStmt.class).size();
        c += n.findAll(CatchClause.class).size();
        c += n.findAll(ConditionalExpr.class).size();
        c += (int) n.findAll(SwitchEntry.class).stream().filter(e -> !e.getLabels().isEmpty()).count();
        c += (int) n.findAll(BinaryExpr.class).stream()
                .filter(b -> b.getOperator() == BinaryExpr.Operator.AND || b.getOperator() == BinaryExpr.Operator.OR).count();
        return c;
    }

    private static Map<String, String> memberHashes(TypeDeclaration<?> type) {
        Map<String, String> out = new LinkedHashMap<>();
        int init = 0;
        for (BodyDeclaration<?> m : type.getMembers()) {
            if (m instanceof FieldDeclaration f) {
                String h = normalisedHash(f);
                for (VariableDeclarator v : f.getVariables()) {
                    out.put(v.getNameAsString(), h);
                }
            } else if (m instanceof InitializerDeclaration i) {
                out.put("<initializer#" + (init++) + ">", normalisedHash(i));
            }
        }
        if (type instanceof EnumDeclaration e) {
            for (EnumConstantDeclaration c : e.getEntries()) {
                out.put(c.getNameAsString(), normalisedHash(c));
            }
        }
        return out;
    }

    private static Set<String> referencedTypes(CompilationUnit cu) {
        Set<String> out = new LinkedHashSet<>();
        for (ImportDeclaration imp : cu.getImports()) {
            String n = imp.getNameAsString();
            if (imp.isAsterisk()) {
                continue;
            }
            String[] parts = n.split("\\.");
            // for static imports the last part is a member; the type is the part before it
            out.add(imp.isStatic() && parts.length > 1 ? parts[parts.length - 2] : parts[parts.length - 1]);
        }
        cu.findAll(ClassOrInterfaceType.class).forEach(t -> out.add(t.getNameAsString()));
        cu.findAll(NameExpr.class).stream().map(NameExpr::getNameAsString)
                .filter(s -> !s.isEmpty() && Character.isUpperCase(s.charAt(0))).forEach(out::add);
        cu.findAll(MethodCallExpr.class).forEach(mc -> mc.getScope().ifPresent(s -> {
            if (s instanceof FieldAccessExpr fa && Character.isUpperCase(fa.getNameAsString().charAt(0))) {
                out.add(fa.getNameAsString());
            }
        }));
        return out;
    }

    public static String normalisedHash(Node node) {
        Node copy = node.clone();
        for (Comment c : copy.getAllContainedComments()) {
            c.remove();
        }
        copy.removeComment();
        return hash(copy.toString());
    }

    public static String hash(String s) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(s.getBytes(StandardCharsets.UTF_8))).substring(0, 16);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    public static boolean isTestPath(String path) {
        if (path == null) {
            return false;
        }
        String p = "/" + path.replace('\\', '/');
        return p.contains("/src/test/") || p.contains("/test/java/");
    }

    private static String kindOf(TypeDeclaration<?> t) {
        if (t instanceof ClassOrInterfaceDeclaration c) {
            return c.isInterface() ? "INTERFACE" : (c.isAbstract() ? "ABSTRACT_CLASS" : "CLASS");
        }
        if (t instanceof EnumDeclaration) {
            return "ENUM";
        }
        return t.getClass().getSimpleName().replace("Declaration", "").toUpperCase();
    }

    private static int line(Node n, boolean begin) {
        return n.getRange().map(r -> begin ? r.begin.line : r.end.line).orElse(0);
    }
}
