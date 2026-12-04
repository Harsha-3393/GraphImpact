package com.graphimpact.resolve;

import com.github.javaparser.JavaParser;
import com.github.javaparser.ParseResult;
import com.github.javaparser.ParserConfiguration;
import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.Node;
import com.github.javaparser.ast.body.BodyDeclaration;
import com.github.javaparser.ast.body.CallableDeclaration;
import com.github.javaparser.ast.body.ClassOrInterfaceDeclaration;
import com.github.javaparser.ast.body.ConstructorDeclaration;
import com.github.javaparser.ast.body.EnumDeclaration;
import com.github.javaparser.ast.body.FieldDeclaration;
import com.github.javaparser.ast.body.InitializerDeclaration;
import com.github.javaparser.ast.body.MethodDeclaration;
import com.github.javaparser.ast.body.TypeDeclaration;
import com.github.javaparser.ast.expr.MethodCallExpr;
import com.github.javaparser.ast.expr.MethodReferenceExpr;
import com.github.javaparser.ast.expr.ObjectCreationExpr;
import com.github.javaparser.ast.stmt.ExplicitConstructorInvocationStmt;
import com.github.javaparser.ast.type.ClassOrInterfaceType;
import com.github.javaparser.resolution.MethodUsage;
import com.github.javaparser.resolution.declarations.ResolvedMethodLikeDeclaration;
import com.github.javaparser.resolution.declarations.ResolvedReferenceTypeDeclaration;
import com.github.javaparser.resolution.types.ResolvedReferenceType;
import com.github.javaparser.resolution.types.ResolvedType;
import com.github.javaparser.symbolsolver.JavaSymbolSolver;
import com.github.javaparser.symbolsolver.resolution.typesolvers.CombinedTypeSolver;
import com.github.javaparser.symbolsolver.resolution.typesolvers.JarTypeSolver;
import com.github.javaparser.symbolsolver.resolution.typesolvers.JavaParserTypeSolver;
import com.github.javaparser.symbolsolver.resolution.typesolvers.ReflectionTypeSolver;
import com.graphimpact.common.MethodIds;
import com.graphimpact.common.TypeNames;
import com.graphimpact.config.GraphImpactProperties;
import com.graphimpact.source.JavaParserFactory;
import com.graphimpact.source.ParsedFile;
import com.graphimpact.source.ParsedMethod;
import com.graphimpact.source.SourceAnalysisService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Accurate dependency extraction with the JavaParser Symbol Solver.
 * <ul>
 *   <li>Method calls, static calls, constructor calls ({@code new}, {@code this(..)}, {@code super(..)}) and method
 *   references are resolved to fully qualified declarations, so overloads and same-named methods in different
 *   classes are distinguished.</li>
 *   <li>Override/implementation relations are derived from resolved ancestors (generic substitution aware), which
 *   lets impact propagate through dynamic dispatch (interface method -> implementation).</li>
 *   <li>Calls that cannot be resolved are recorded explicitly as {@link UnresolvedCall}; no edge is guessed.</li>
 * </ul>
 */
@Service
public class DependencyResolutionService {
    private static final Logger log = LoggerFactory.getLogger(DependencyResolutionService.class);

    private final JavaParserFactory parserFactory;
    private final SourceAnalysisService sourceAnalysis;
    private final GraphImpactProperties properties;

    public DependencyResolutionService(JavaParserFactory parserFactory, SourceAnalysisService sourceAnalysis,
                                       GraphImpactProperties properties) {
        this.parserFactory = parserFactory;
        this.sourceAnalysis = sourceAnalysis;
        this.properties = properties;
    }

    /** Builds a reusable parser whose symbol solver sees all source roots of the snapshot. */
    public JavaParser newResolvingParser(ResolutionContext ctx) {
        ParserConfiguration typeSolverCfg = parserFactory.configuration();
        CombinedTypeSolver typeSolver = new CombinedTypeSolver();
        typeSolver.add(new ReflectionTypeSolver());
        for (String root : ctx.sourceRoots()) {
            Path p = ctx.snapshotRoot().resolve(root);
            if (Files.isDirectory(p)) {
                typeSolver.add(new JavaParserTypeSolver(p, typeSolverCfg));
            }
        }
        for (String jar : properties.getAnalysis().getExtraClasspathJars()) {
            try {
                typeSolver.add(new JarTypeSolver(Path.of(jar)));
            } catch (IOException | RuntimeException e) {
                log.warn("Ignoring classpath jar {}: {}", jar, e.getMessage());
            }
        }
        ParserConfiguration cfg = parserFactory.configuration();
        cfg.setSymbolResolver(new JavaSymbolSolver(typeSolver));
        return new JavaParser(cfg);
    }

    public ResolvedFile resolveFile(JavaParser parser, ResolutionContext ctx, String relativePath) {
        Path file = ctx.snapshotRoot().resolve(relativePath);
        String content;
        try {
            content = Files.readString(file, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new com.graphimpact.exception.AnalysisException("Cannot read snapshot file " + file + ": " + e.getMessage(), e);
        }
        ParseResult<CompilationUnit> result = parser.parse(content);
        List<String> problems = new ArrayList<>();
        result.getProblems().forEach(p -> problems.add(p.getVerboseMessage()));
        Optional<CompilationUnit> cuOpt = result.getResult();
        if (cuOpt.isEmpty()) {
            ParsedFile empty = sourceAnalysis.parse(relativePath, content);
            return new ResolvedFile(empty, List.of(), List.of(), List.of(), List.of(), 0, List.of());
        }
        CompilationUnit cu = cuOpt.get();
        ParsedFile parsed = sourceAnalysis.analyse(relativePath, cu, problems, SourceAnalysisService.hash(content));
        Accumulator acc = new Accumulator(ctx);
        String pkg = parsed.packageName();
        for (TypeDeclaration<?> type : SourceAnalysisService.namedTypes(cu)) {
            String classFqn = SourceAnalysisService.fqnOf(type, pkg);
            resolveTypeRelations(type, classFqn, acc);
            List<String> ctorIds = new ArrayList<>();
            for (BodyDeclaration<?> member : type.getMembers()) {
                if (member instanceof ConstructorDeclaration c) {
                    ctorIds.add(MethodIds.of(classFqn, MethodIds.CONSTRUCTOR, SourceAnalysisService.paramTypes(c)));
                }
            }
            for (BodyDeclaration<?> member : type.getMembers()) {
                if (member instanceof MethodDeclaration || member instanceof ConstructorDeclaration) {
                    CallableDeclaration<?> callable = (CallableDeclaration<?>) member;
                    String name = callable instanceof ConstructorDeclaration ? MethodIds.CONSTRUCTOR : callable.getNameAsString();
                    String fromId = MethodIds.of(classFqn, name, SourceAnalysisService.paramTypes(callable));
                    resolveInvocations(callable, List.of(fromId), null, acc);
                } else if ((member instanceof FieldDeclaration f && !f.isStatic())
                        || (member instanceof InitializerDeclaration i && !i.isStatic())) {
                    // instance field initialisers and initializer blocks run as part of every constructor
                    if (!ctorIds.isEmpty()) {
                        resolveInvocations(member, ctorIds, "FIELD_INITIALIZER", acc);
                    }
                }
            }
            resolveOverrides(type, classFqn, parsed, acc);
        }
        return new ResolvedFile(parsed, acc.calls, acc.overrides, acc.relations, acc.unresolved, acc.external, acc.unresolvedSupertypes);
    }

    private void resolveInvocations(Node scope, List<String> fromIds, String forcedKind, Accumulator acc) {
        for (MethodCallExpr call : scope.findAll(MethodCallExpr.class)) {
            int line = line(call);
            try {
                var decl = call.resolve();
                String kind = forcedKind != null ? forcedKind : (decl.isStatic() ? "STATIC_CALL" : "METHOD_CALL");
                acc.edge(fromIds, idOf(decl), kind, line);
            } catch (Exception | StackOverflowError e) {
                acc.unresolved(fromIds, call.getNameAsString(), line, e);
            }
        }
        for (ObjectCreationExpr creation : scope.findAll(ObjectCreationExpr.class)) {
            int line = line(creation);
            try {
                var decl = creation.resolve();
                acc.edge(fromIds, idOf(decl), forcedKind != null ? forcedKind : "CONSTRUCTOR_CALL", line);
            } catch (Exception | StackOverflowError e) {
                acc.unresolved(fromIds, "new " + creation.getType().getNameAsString(), line, e);
            }
        }
        for (ExplicitConstructorInvocationStmt inv : scope.findAll(ExplicitConstructorInvocationStmt.class)) {
            int line = line(inv);
            try {
                var decl = inv.resolve();
                acc.edge(fromIds, idOf(decl), "SUPER_OR_THIS_CONSTRUCTOR", line);
            } catch (Exception | StackOverflowError e) {
                acc.unresolved(fromIds, inv.isThis() ? "this(..)" : "super(..)", line, e);
            }
        }
        for (MethodReferenceExpr ref : scope.findAll(MethodReferenceExpr.class)) {
            int line = line(ref);
            try {
                var decl = ref.resolve();
                acc.edge(fromIds, idOf(decl), "METHOD_REFERENCE", line);
            } catch (Exception | StackOverflowError e) {
                acc.unresolved(fromIds, "::" + ref.getIdentifier(), line, e);
            }
        }
    }

    private void resolveTypeRelations(TypeDeclaration<?> type, String classFqn, Accumulator acc) {
        List<ClassOrInterfaceType> ext = new ArrayList<>();
        List<ClassOrInterfaceType> impl = new ArrayList<>();
        boolean isInterface = false;
        if (type instanceof ClassOrInterfaceDeclaration c) {
            ext.addAll(c.getExtendedTypes());
            impl.addAll(c.getImplementedTypes());
            isInterface = c.isInterface();
        } else if (type instanceof EnumDeclaration e) {
            impl.addAll(e.getImplementedTypes());
        }
        for (ClassOrInterfaceType t : ext) {
            relation(classFqn, t, "EXTENDS", acc);
        }
        for (ClassOrInterfaceType t : impl) {
            relation(classFqn, t, isInterface ? "EXTENDS" : "IMPLEMENTS", acc);
        }
    }

    private void relation(String fromFqn, ClassOrInterfaceType t, String kind, Accumulator acc) {
        try {
            ResolvedType rt = t.resolve();
            if (rt.isReferenceType()) {
                String target = rt.asReferenceType().getQualifiedName();
                if (acc.ctx.isProjectClass().test(target)) {
                    acc.relations.add(new TypeRelation(fromFqn, target, kind));
                }
            }
        } catch (Exception | StackOverflowError e) {
            acc.unresolvedSupertypes.add(fromFqn + " " + kind.toLowerCase() + " " + t.getNameAsString());
        }
    }

    private void resolveOverrides(TypeDeclaration<?> type, String classFqn, ParsedFile parsed, Accumulator acc) {
        List<ParsedMethod> candidates = parsed.methods().stream()
                .filter(m -> m.classFqn().equals(classFqn) && !m.constructor() && !m.isStatic() && !"private".equals(m.visibility()))
                .toList();
        if (candidates.isEmpty()) {
            return;
        }
        List<ResolvedReferenceType> ancestors;
        try {
            ResolvedReferenceTypeDeclaration rtd = type.resolve();
            ancestors = rtd.getAllAncestors();
        } catch (Exception | StackOverflowError e) {
            acc.unresolvedSupertypes.add(classFqn + " ancestors: " + e.getClass().getSimpleName());
            return;
        }
        Set<String> seen = new HashSet<>();
        for (ResolvedReferenceType anc : ancestors) {
            String ancName = anc.getQualifiedName();
            if (!acc.ctx.isProjectClass().test(ancName) || ancName.equals(classFqn)) {
                continue;
            }
            Set<MethodUsage> usages;
            try {
                usages = anc.getDeclaredMethods();
            } catch (Exception | StackOverflowError e) {
                acc.unresolvedSupertypes.add(classFqn + " methods of " + ancName + ": " + e.getClass().getSimpleName());
                continue;
            }
            for (MethodUsage mu : usages) {
                for (ParsedMethod m : candidates) {
                    if (!mu.getName().equals(m.name()) || mu.getNoParams() != m.paramTypes().size()) {
                        continue;
                    }
                    boolean same = true;
                    for (int i = 0; i < m.paramTypes().size() && same; i++) {
                        same = TypeNames.simpleErasure(mu.getParamTypes().get(i).describe()).equals(m.paramTypes().get(i));
                    }
                    if (same) {
                        try {
                            String target = idOf(mu.getDeclaration());
                            if (!target.equals(m.id()) && seen.add(m.id() + "->" + target)) {
                                acc.overrides.add(new OverrideEdge(m.id(), target));
                            }
                        } catch (Exception e) {
                            acc.unresolvedSupertypes.add(m.id() + " override target: " + e.getClass().getSimpleName());
                        }
                    }
                }
            }
        }
    }

    /**
     * Computes the GraphImpact identity of a resolved declaration. Source-based declarations are mapped through
     * their AST so the identity is byte-for-byte identical to the one produced by parse-only analysis.
     */
    static String idOf(ResolvedMethodLikeDeclaration decl) {
        Optional<Node> ast = astOf(decl);
        if (ast.isPresent() && ast.get() instanceof CallableDeclaration<?> callable) {
            Optional<TypeDeclaration> owner = callable.findAncestor(TypeDeclaration.class);
            if (owner.isPresent()) {
                String pkg = callable.findCompilationUnit()
                        .flatMap(CompilationUnit::getPackageDeclaration).map(p -> p.getNameAsString()).orElse("");
                String cls = SourceAnalysisService.fqnOf((TypeDeclaration<?>) owner.get(), pkg);
                String name = callable instanceof ConstructorDeclaration ? MethodIds.CONSTRUCTOR : callable.getNameAsString();
                return MethodIds.of(cls, name, SourceAnalysisService.paramTypes(callable));
            }
        }
        String cls = decl.declaringType().getQualifiedName();
        boolean ctor = decl instanceof com.github.javaparser.resolution.declarations.ResolvedConstructorDeclaration;
        List<String> params = new ArrayList<>();
        for (int i = 0; i < decl.getNumberOfParams(); i++) {
            params.add(TypeNames.simpleErasure(decl.getParam(i).describeType()));
        }
        return MethodIds.of(cls, ctor ? MethodIds.CONSTRUCTOR : decl.getName(), params);
    }

    private static Optional<Node> astOf(ResolvedMethodLikeDeclaration decl) {
        try {
            Optional<?> ast = Optional.empty();
            if (decl instanceof com.github.javaparser.resolution.declarations.ResolvedMethodDeclaration md) {
                ast = md.toAst();
            } else if (decl instanceof com.github.javaparser.resolution.declarations.ResolvedConstructorDeclaration cd) {
                ast = cd.toAst();
            }
            return ast.filter(Node.class::isInstance).map(Node.class::cast);
        } catch (UnsupportedOperationException e) {
            return Optional.empty();
        }
    }

    private static int line(Node n) {
        return n.getRange().map(r -> r.begin.line).orElse(0);
    }

    private static final class Accumulator {
        final ResolutionContext ctx;
        final List<CallEdge> calls = new ArrayList<>();
        final List<OverrideEdge> overrides = new ArrayList<>();
        final List<TypeRelation> relations = new ArrayList<>();
        final List<UnresolvedCall> unresolved = new ArrayList<>();
        final List<String> unresolvedSupertypes = new ArrayList<>();
        int external;

        Accumulator(ResolutionContext ctx) {
            this.ctx = ctx;
        }

        void edge(List<String> fromIds, String toId, String kind, int line) {
            if (!ctx.isProjectClass().test(MethodIds.classOf(toId))) {
                external++;
                return;
            }
            for (String from : fromIds) {
                calls.add(new CallEdge(from, toId, kind, line));
            }
        }

        void unresolved(List<String> fromIds, String name, int line, Throwable e) {
            // project method names contain plain method names and "new:<SimpleClassName>" for project types
            String key = name.startsWith("new ") ? "new:" + name.substring(4) : name.replace("::", "");
            boolean candidate = ctx.projectMethodNames().contains(key);
            String reason = e.getClass().getSimpleName();
            for (String from : fromIds) {
                unresolved.add(new UnresolvedCall(from, name, line, reason, candidate));
            }
        }
    }
}
