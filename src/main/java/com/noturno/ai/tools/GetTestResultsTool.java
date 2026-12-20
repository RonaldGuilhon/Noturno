package com.noturno.ai.tools;

import com.noturno.service.WorkspaceService;
import org.springframework.stereotype.Component;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Le os relatorios do Surefire (target/surefire-reports/*.xml) e resume o
 * resultado da ultima execucao de testes: total, falhas, erros, ignorados e
 * as falhas com a mensagem de erro. Somente leitura (nao executa nada).
 */
@Component
public class GetTestResultsTool implements AgentTool {

    private static final int MAX_FAILURES = 20;

    private final WorkspaceService workspaceService;

    public GetTestResultsTool(WorkspaceService workspaceService) {
        this.workspaceService = workspaceService;
    }

    @Override public String getName() { return "get_test_results"; }

    @Override public List<String> getAliases() {
        return Arrays.asList("resultado_testes", "ler_resultados_testes");
    }

    @Override public String getDescription() {
        return "Le o resultado da ultima execucao de testes (relatorios do Maven Surefire) e informa quantos testes "
                + "rodaram, quantos passaram/falharam/foram ignorados e as mensagens de erro. "
                + "Use depois de run_tests para interpretar as falhas; somente leitura (nao executa testes).";
    }

    @Override public Map<String, Object> getSchema() {
        return ToolSupport.schema(new HashMap<String, Object>(), new String[0]);
    }

    @Override public boolean requiresApproval() { return false; }

    @Override public String execute(Map<String, Object> arguments, ToolContext context) {
        try {
            Path root = workspaceService.getWorkspaceRoot();
            Path reports = root.resolve("target").resolve("surefire-reports");
            if (!Files.isDirectory(reports)) {
                return "Nenhum relatorio de teste encontrado em target/surefire-reports. Rode os testes antes.";
            }
            List<Path> xmls = new ArrayList<Path>();
            Files.list(reports).filter(p -> p.getFileName().toString().endsWith(".xml")).forEach(xmls::add);
            if (xmls.isEmpty()) return "Nenhum relatorio XML do Surefire encontrado em target/surefire-reports.";

            int total = 0, failures = 0, errors = 0, skipped = 0;
            List<String> failing = new ArrayList<String>();
            for (Path xml : xmls) {
                int[] counts = parseReport(xml, failing);
                total += counts[0];
                failures += counts[1];
                errors += counts[2];
                skipped += counts[3];
            }
            StringBuilder sb = new StringBuilder("RESULTADO DOS TESTES (Surefire):\n");
            sb.append("arquivos de relatorio: ").append(xmls.size()).append('\n');
            sb.append("testes: ").append(total)
                    .append(" | falhas: ").append(failures)
                    .append(" | erros: ").append(errors)
                    .append(" | ignorados: ").append(skipped).append('\n');
            sb.append("resultado: ").append((failures == 0 && errors == 0) ? "TODOS PASSARAM" : "FALHOU").append('\n');
            if (!failing.isEmpty()) {
                sb.append("\nFALHAS:\n");
                for (String f : failing) sb.append("- ").append(f).append('\n');
            }
            return sb.toString();
        } catch (Exception e) {
            return "Erro ao ler os resultados dos testes: " + e.getMessage();
        }
    }

    /** Retorna [total, failures, errors, skipped] e acumula falhas em 'failing'. */
    private int[] parseReport(Path xml, List<String> failing) {
        int[] counts = new int[4];
        try {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false);
            factory.setExpandEntityReferences(false);
            DocumentBuilder builder = factory.newDocumentBuilder();
            Document doc = builder.parse(xml.toFile());
            Element rootEl = doc.getDocumentElement();
            if (rootEl == null) return counts;
            counts[0] = attr(rootEl, "tests");
            counts[1] = attr(rootEl, "failures");
            counts[2] = attr(rootEl, "errors");
            counts[3] = attr(rootEl, "skipped");

            NodeList cases = doc.getElementsByTagName("testcase");
            for (int i = 0; i < cases.getLength(); i++) {
                Node node = cases.item(i);
                if (!(node instanceof Element)) continue;
                Element tc = (Element) node;
                Element issue = firstChild(tc, "failure");
                if (issue == null) issue = firstChild(tc, "error");
                if (issue == null) continue;
                if (failing.size() >= MAX_FAILURES) continue;
                String cls = tc.getAttribute("classname");
                String name = tc.getAttribute("name");
                String msg = issue.getAttribute("message");
                if (msg == null || msg.trim().isEmpty()) {
                    String text = issue.getTextContent();
                    msg = text == null ? "" : text.trim();
                }
                if (msg != null && msg.length() > 300) msg = msg.substring(0, 300) + "...";
                failing.add(cls + "." + name + " -> " + (msg == null ? "" : msg.trim()));
            }
        } catch (Exception e) {
            counts[1] += 0; // relatorio ilegivel: ignora
        }
        return counts;
    }

    private static int attr(Element el, String name) {
        String v = el.getAttribute(name);
        if (v == null || v.trim().isEmpty()) return 0;
        try {
            return Integer.parseInt(v.trim());
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static Element firstChild(Element parent, String tag) {
        NodeList nodes = parent.getElementsByTagName(tag);
        if (nodes.getLength() == 0) return null;
        Node n = nodes.item(0);
        return (n instanceof Element) ? (Element) n : null;
    }
}
