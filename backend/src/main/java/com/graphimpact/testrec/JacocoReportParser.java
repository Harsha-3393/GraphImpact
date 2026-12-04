package com.graphimpact.testrec;

import com.graphimpact.common.MethodIds;
import com.graphimpact.common.TypeNames;
import com.graphimpact.exception.BadRequestException;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** Parses JaCoCo XML reports (report.dtd format) into covered methods with GraphImpact identities. */
public final class JacocoReportParser {

    public record CoveredMethod(String classFqn, String name, List<String> paramTypes, int coveredLines) {
        public String id() {
            return MethodIds.of(classFqn, name, paramTypes);
        }
    }

    public record Report(String name, List<CoveredMethod> coveredMethods) {
    }

    private JacocoReportParser() {
    }

    public static Report parse(Path file) {
        try (InputStream in = Files.newInputStream(file)) {
            return parse(in);
        } catch (java.io.IOException e) {
            throw new BadRequestException("Cannot read JaCoCo report " + file + ": " + e.getMessage(), e);
        }
    }

    public static Report parse(InputStream in) {
        try {
            DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
            f.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false);
            f.setFeature("http://xml.org/sax/features/external-general-entities", false);
            f.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
            f.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
            f.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
            f.setExpandEntityReferences(false);
            DocumentBuilder b = f.newDocumentBuilder();
            Document doc = b.parse(in);
            Element root = doc.getDocumentElement();
            if (!"report".equals(root.getTagName())) {
                throw new BadRequestException("Not a JaCoCo XML report (root element is <" + root.getTagName() + ">)");
            }
            List<CoveredMethod> out = new ArrayList<>();
            NodeList classes = root.getElementsByTagName("class");
            for (int i = 0; i < classes.getLength(); i++) {
                Element cls = (Element) classes.item(i);
                String classFqn = cls.getAttribute("name").replace('/', '.').replace('$', '.');
                if (cls.getAttribute("name").matches(".*\\$\\d+$")) {
                    continue; // anonymous class
                }
                NodeList methods = cls.getElementsByTagName("method");
                for (int j = 0; j < methods.getLength(); j++) {
                    Element m = (Element) methods.item(j);
                    String name = m.getAttribute("name");
                    if (name.equals("<clinit>") || name.contains("$")) {
                        continue; // static init, lambdas, synthetic accessors
                    }
                    int covered = coveredLines(m);
                    if (covered > 0) {
                        out.add(new CoveredMethod(classFqn, name, descriptorParams(m.getAttribute("desc")), covered));
                    }
                }
            }
            return new Report(root.getAttribute("name"), out);
        } catch (BadRequestException e) {
            throw e;
        } catch (Exception e) {
            throw new BadRequestException("Invalid JaCoCo XML report: " + e.getMessage(), e);
        }
    }

    private static int coveredLines(Element method) {
        NodeList counters = method.getElementsByTagName("counter");
        int instr = 0;
        for (int k = 0; k < counters.getLength(); k++) {
            Element c = (Element) counters.item(k);
            if ("LINE".equals(c.getAttribute("type"))) {
                return Integer.parseInt(c.getAttribute("covered"));
            }
            if ("INSTRUCTION".equals(c.getAttribute("type"))) {
                instr = Integer.parseInt(c.getAttribute("covered"));
            }
        }
        return instr > 0 ? 1 : 0;
    }

    /** JVM method descriptor parameters to simple erased type names, e.g. (Ljava/lang/String;[I)V -> [String, int[]]. */
    public static List<String> descriptorParams(String desc) {
        List<String> out = new ArrayList<>();
        if (desc == null || !desc.startsWith("(")) {
            return out;
        }
        int i = 1;
        while (i < desc.length() && desc.charAt(i) != ')') {
            int dims = 0;
            while (desc.charAt(i) == '[') {
                dims++;
                i++;
            }
            char c = desc.charAt(i);
            String type;
            if (c == 'L') {
                int end = desc.indexOf(';', i);
                type = TypeNames.simpleErasure(desc.substring(i + 1, end).replace('/', '.').replace('$', '.'));
                i = end + 1;
            } else {
                type = switch (c) {
                    case 'Z' -> "boolean";
                    case 'B' -> "byte";
                    case 'C' -> "char";
                    case 'S' -> "short";
                    case 'I' -> "int";
                    case 'J' -> "long";
                    case 'F' -> "float";
                    case 'D' -> "double";
                    default -> "?";
                };
                i++;
            }
            out.add(type + "[]".repeat(dims));
        }
        return out;
    }
}
