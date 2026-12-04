package com.graphimpact.unit;

import com.github.javaparser.JavaParser;
import com.graphimpact.config.GraphImpactProperties;
import com.graphimpact.resolve.CallEdge;
import com.graphimpact.resolve.DependencyResolutionService;
import com.graphimpact.resolve.OverrideEdge;
import com.graphimpact.resolve.ResolutionContext;
import com.graphimpact.resolve.ResolvedFile;
import com.graphimpact.resolve.TypeRelation;
import com.graphimpact.source.JavaParserFactory;
import com.graphimpact.support.TestSupport;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DependencyResolutionServiceTest {
    @TempDir
    Path root;
    private DependencyResolutionService resolver;
    private ResolutionContext ctx;
    private JavaParser parser;

    @BeforeEach
    void setUp() throws Exception {
        write("src/main/java/com/acme/Repo.java", """
                package com.acme;
                public interface Repo<T> { void save(T item); T find(String id); }
                """);
        write("src/main/java/com/acme/Order.java", """
                package com.acme;
                public class Order {
                    private final String id;
                    public Order(String id) { this.id = id; }
                    public Order() { this("generated"); }
                    public String getId() { return id; }
                }
                """);
        write("src/main/java/com/acme/OrderRepo.java", """
                package com.acme;
                import java.util.HashMap;
                import java.util.Map;
                public class OrderRepo implements Repo<Order> {
                    private final Map<String, Order> data = new HashMap<>();
                    @Override public void save(Order item) { data.put(item.getId(), item); }
                    @Override public Order find(String id) { return data.get(id); }
                }
                """);
        write("src/main/java/com/acme/Service.java", """
                package com.acme;
                import java.util.List;
                public class Service {
                    private final Repo<Order> repo;
                    private final Order defaultOrder = new Order("default");
                    public Service(Repo<Order> repo) { this.repo = repo; }
                    public void place(String id) { place(new Order(id)); }
                    public void place(Order o) { repo.save(o); Util.log(o.getId()); }
                    public void placeAll(List<String> ids) { ids.forEach(this::place); }
                    public void broken() { missingHelper(42); }
                    public void place(String id, int qty) { unknownLib.place(id); }
                }
                """);
        write("src/main/java/com/acme/Util.java", """
                package com.acme;
                public final class Util { static void log(String s) { System.out.println(s); } }
                """);
        GraphImpactProperties p = TestSupport.properties();
        JavaParserFactory factory = new JavaParserFactory(p);
        resolver = new DependencyResolutionService(factory, TestSupport.sourceAnalysis(p), p);
        Set<String> classes = Set.of("com.acme.Repo", "com.acme.Order", "com.acme.OrderRepo", "com.acme.Service", "com.acme.Util");
        ctx = new ResolutionContext(root, List.of("src/main/java"), classes::contains,
                Set.of("save", "find", "getId", "place", "placeAll", "log", "broken", "new:Order", "new:Service"));
        parser = resolver.newResolvingParser(ctx);
    }

    private void write(String rel, String content) throws Exception {
        Path p = root.resolve(rel);
        Files.createDirectories(p.getParent());
        Files.writeString(p, content);
    }

    private static boolean has(List<CallEdge> calls, String from, String to, String kind) {
        return calls.stream().anyMatch(c -> c.fromId().equals(from) && c.toId().equals(to) && c.kind().equals(kind));
    }

    @Test
    void resolvesOverloadsConstructorsStaticCallsAndMethodReferences() {
        ResolvedFile f = resolver.resolveFile(parser, ctx, "src/main/java/com/acme/Service.java");
        List<CallEdge> c = f.calls();
        // overload selection by argument type
        assertTrue(has(c, "com.acme.Service#place(String)", "com.acme.Service#place(Order)", "METHOD_CALL"));
        assertTrue(has(c, "com.acme.Service#place(String)", "com.acme.Order#<init>(String)", "CONSTRUCTOR_CALL"));
        // call through a generic interface resolves to the interface declaration (T erased to its name)
        assertTrue(has(c, "com.acme.Service#place(Order)", "com.acme.Repo#save(T)", "METHOD_CALL"));
        assertTrue(has(c, "com.acme.Service#place(Order)", "com.acme.Util#log(String)", "STATIC_CALL"));
        assertTrue(has(c, "com.acme.Service#place(Order)", "com.acme.Order#getId()", "METHOD_CALL"));
        // method reference this::place over an overloaded name: either resolved to the right overload, or recorded
        // explicitly as unresolved; never linked to a wrong overload
        boolean resolvedRef = has(c, "com.acme.Service#placeAll(List)", "com.acme.Service#place(String)", "METHOD_REFERENCE");
        boolean recorded = f.unresolved().stream().anyMatch(u -> u.fromId().equals("com.acme.Service#placeAll(List)"));
        assertTrue(resolvedRef || recorded);
        assertFalse(has(c, "com.acme.Service#placeAll(List)", "com.acme.Service#place(Order)", "METHOD_REFERENCE"));
        // instance field initialiser is attributed to the constructors
        assertTrue(has(c, "com.acme.Service#<init>(Repo)", "com.acme.Order#<init>(String)", "FIELD_INITIALIZER"));
        // JDK calls are external, never edges
        assertFalse(c.stream().anyMatch(e -> e.toId().startsWith("java.")));
        assertTrue(f.externalCalls() > 0 || c.size() > 0);
    }

    @Test
    void unresolvedCallsAreRecordedNotInvented() {
        ResolvedFile f = resolver.resolveFile(parser, ctx, "src/main/java/com/acme/Service.java");
        assertTrue(f.unresolved().stream().anyMatch(u -> u.calleeName().equals("missingHelper") && !u.projectCandidate()));
        assertTrue(f.unresolved().stream().anyMatch(u -> u.calleeName().equals("place") && u.projectCandidate()),
                "unknownLib.place(..) cannot be resolved but shares a name with project methods");
        assertFalse(f.calls().stream().anyMatch(e -> e.fromId().equals("com.acme.Service#broken()")));
    }

    @Test
    void thisConstructorCall() {
        ResolvedFile f = resolver.resolveFile(parser, ctx, "src/main/java/com/acme/Order.java");
        assertTrue(has(f.calls(), "com.acme.Order#<init>()", "com.acme.Order#<init>(String)", "SUPER_OR_THIS_CONSTRUCTOR"));
    }

    @Test
    void overridesAndTypeRelationsThroughGenerics() {
        ResolvedFile f = resolver.resolveFile(parser, ctx, "src/main/java/com/acme/OrderRepo.java");
        List<OverrideEdge> o = f.overrides();
        assertTrue(o.contains(new OverrideEdge("com.acme.OrderRepo#save(Order)", "com.acme.Repo#save(T)")), o.toString());
        assertTrue(o.contains(new OverrideEdge("com.acme.OrderRepo#find(String)", "com.acme.Repo#find(String)")), o.toString());
        assertEquals(List.of(new TypeRelation("com.acme.OrderRepo", "com.acme.Repo", "IMPLEMENTS")), f.typeRelations());
    }
}
