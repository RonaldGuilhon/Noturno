package com.noturno.ai.tools;

import com.noturno.model.WorkspaceItem;
import com.noturno.service.WorkspaceService;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

@Component
public class ListFilesTool implements AgentTool {

    private static final int DEFAULT_MAX_ITEMS = 400;
    private static final int MAX_ITEMS_LIMIT = 2000;

    private final WorkspaceService workspaceService;

    public ListFilesTool(WorkspaceService workspaceService) {
        this.workspaceService = workspaceService;
    }

    @Override public String getName() { return "list_dir"; }

    @Override public List<String> getAliases() {
        return Arrays.asList("listar_arquivos", "list_files", "ls");
    }

    @Override public String getDescription() {
        return "Lista arquivos e diretorios do workspace em formato de arvore, com resumo e filtros opcionais. "
                + "Use para entender a estrutura do projeto e localizar classes, beans, DAOs, entidades, services e configs. "
                + "Por padrao ignora diretorios ocultos, dependencias e build ja filtrados pelo workspace.";
    }

    @Override public Map<String, Object> getSchema() {
        Map<String, Object> props = new HashMap<String, Object>();
        props.put("path", ToolSupport.stringProp(
                "Opcional. Diretorio/arquivo base para listar (relativo ao workspace). Ex.: src/main/java"));
        props.put("extensao", ToolSupport.stringProp(
                "Opcional. Filtra por extensao (ex.: java, xml, xhtml)."));
        props.put("nome", ToolSupport.stringProp(
                "Opcional. Filtra por nome/caminho contendo este texto."));
        props.put("somente", ToolSupport.stringProp(
                "Opcional. 'arquivos', 'pastas' ou 'todos' (padrao: todos)."));
        props.put("max_itens", ToolSupport.stringProp(
                "Opcional. Limite de itens retornados (padrao: 400, maximo: 2000)."));
        return ToolSupport.schema(props);
    }

    @Override public boolean requiresApproval() { return false; }

    @Override public String execute(Map<String, Object> arguments, ToolContext context) {
        try {
            String basePath = normalizePath(ToolSupport.firstArg(arguments, "path", "diretorio", "dir"));
            String extFilter = normalizeExt(ToolSupport.firstArg(arguments, "extensao", "ext", "extension"));
            String nameFilter = normalizeLower(ToolSupport.firstArg(arguments, "nome", "name", "contains"));
            String only = normalizeLower(ToolSupport.firstArg(arguments, "somente", "tipo", "only"));
            int maxItems = parseMaxItems(ToolSupport.firstArg(arguments, "max_itens", "maxItems", "limit"));

            List<WorkspaceItem> items = workspaceService.listWorkspace();
            if (items == null || items.isEmpty()) {
                return workspaceHeader() + "ARQUIVOS DO WORKSPACE:\nNenhum arquivo ou diretorio encontrado.";
            }

            Set<String> seen = new LinkedHashSet<String>();
            List<WorkspaceItem> filtered = new ArrayList<WorkspaceItem>();
            for (WorkspaceItem item : items) {
                if (item == null || item.getPath() == null) continue;
                String path = normalizePath(item.getPath());
                if (path.isEmpty()) continue;
                String type = normalizeType(item.getType());
                if (!seen.add(type + "|" + path)) continue;
                if (!matchesBase(path, basePath)) continue;
                if (!matchesOnly(type, only)) continue;
                if (!matchesExt(path, type, extFilter)) continue;
                if (!matchesName(path, nameFilter)) continue;
                filtered.add(new WorkspaceItem(path, type));
            }

            if (filtered.isEmpty()) {
                StringBuilder empty = new StringBuilder();
                empty.append(workspaceHeader());
                empty.append("ARQUIVOS DO WORKSPACE:\n");
                empty.append("Nenhum item encontrado");
                if (!basePath.isEmpty()) empty.append(" em '").append(basePath).append("'");
                if (!extFilter.isEmpty()) empty.append(" com extensao '.").append(extFilter).append("'");
                if (!nameFilter.isEmpty()) empty.append(" contendo '").append(nameFilter).append("'");
                if (isFilesOnly(only)) empty.append(" (somente arquivos)");
                else if (isFoldersOnly(only)) empty.append(" (somente pastas)");
                empty.append(".\n");
                return empty.toString();
            }

            Collections.sort(filtered, new Comparator<WorkspaceItem>() {
                @Override
                public int compare(WorkspaceItem a, WorkspaceItem b) {
                    return compareTreeOrder(a, b);
                }
            });

            int total = filtered.size();
            int files = 0;
            int directories = 0;
            for (WorkspaceItem item : filtered) {
                if ("folder".equals(item.getType())) directories++;
                else files++;
            }

            int returned = Math.min(total, maxItems);
            StringBuilder sb = new StringBuilder();
            sb.append(workspaceHeader());
            sb.append("ARQUIVOS DO WORKSPACE");
            if (!basePath.isEmpty()) sb.append(" (base: ").append(basePath).append(")");
            sb.append(":\n\n");
            sb.append("RESUMO:\n");
            sb.append("- Arquivos: ").append(files).append('\n');
            sb.append("- Diretorios: ").append(directories).append('\n');
            sb.append("- Total: ").append(total).append('\n');
            sb.append("- Retornados: ").append(returned).append('\n');
            sb.append("- Listagem completa: ").append(total <= maxItems ? "Sim" : "Nao").append('\n');
            if (!extFilter.isEmpty()) sb.append("- Filtro extensao: .").append(extFilter).append('\n');
            if (!nameFilter.isEmpty()) sb.append("- Filtro nome: ").append(nameFilter).append('\n');
            if (isFilesOnly(only)) sb.append("- Filtro tipo: arquivos\n");
            else if (isFoldersOnly(only)) sb.append("- Filtro tipo: pastas\n");
            sb.append("\nESTRUTURA:\n");

            for (int i = 0; i < returned; i++) {
                WorkspaceItem item = filtered.get(i);
                sb.append(renderLine(item, basePath)).append('\n');
            }

            if (total > maxItems) {
                sb.append("\n[LISTA TRUNCADA]\n");
                sb.append("Existem ").append(total - maxItems).append(" itens nao exibidos. ");
                sb.append("Refine com 'path', 'extensao', 'nome' ou aumente 'max_itens'.\n");
            }
            return sb.toString();
        } catch (Exception e) {
            String msg = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            return "ERRO AO LISTAR WORKSPACE: " + msg;
        }
    }

    private String workspaceHeader() {
        try {
            java.nio.file.Path root = workspaceService.getWorkspaceRoot();
            if (root != null && root.getFileName() != null) {
                return "WORKSPACE: " + root.getFileName().toString() + "\n\n";
            }
        } catch (Exception ignored) {
        }
        return "";
    }

    private static String normalizePath(String path) {
        if (path == null) return "";
        String p = path.trim().replace('\\', '/');
        while (p.startsWith("./")) p = p.substring(2);
        while (p.startsWith("/")) p = p.substring(1);
        while (p.endsWith("/") && p.length() > 1) p = p.substring(0, p.length() - 1);
        return p;
    }

    private static String normalizeType(String type) {
        String t = type == null ? "" : type.trim().toLowerCase(Locale.ROOT);
        if ("directory".equals(t) || "dir".equals(t) || "folder".equals(t)) return "folder";
        return "file";
    }

    private static String normalizeLower(String value) {
        if (value == null) return "";
        String v = value.trim().toLowerCase(Locale.ROOT);
        return v;
    }

    private static String normalizeExt(String ext) {
        String e = normalizeLower(ext);
        if (e.startsWith(".")) e = e.substring(1);
        return e;
    }

    private static int parseMaxItems(String value) {
        if (value == null || value.trim().isEmpty()) return DEFAULT_MAX_ITEMS;
        try {
            int n = Integer.parseInt(value.trim());
            if (n < 1) return DEFAULT_MAX_ITEMS;
            return Math.min(n, MAX_ITEMS_LIMIT);
        } catch (Exception ignored) {
            return DEFAULT_MAX_ITEMS;
        }
    }

    private static boolean matchesBase(String path, String basePath) {
        if (basePath == null || basePath.isEmpty()) return true;
        return path.equals(basePath) || path.startsWith(basePath + "/");
    }

    private static boolean isFilesOnly(String only) {
        return "arquivo".equals(only) || "arquivos".equals(only) || "file".equals(only) || "files".equals(only);
    }

    private static boolean isFoldersOnly(String only) {
        return "pasta".equals(only) || "pastas".equals(only) || "dir".equals(only) || "dirs".equals(only)
                || "folder".equals(only) || "folders".equals(only) || "diretorio".equals(only) || "diretorios".equals(only);
    }

    private static boolean matchesOnly(String type, String only) {
        if (only == null || only.isEmpty() || "todos".equals(only) || "all".equals(only)) return true;
        if (isFilesOnly(only)) return "file".equals(type);
        if (isFoldersOnly(only)) return "folder".equals(type);
        return true;
    }

    private static boolean matchesExt(String path, String type, String extFilter) {
        if (extFilter == null || extFilter.isEmpty()) return true;
        if (!"file".equals(type)) return false;
        String lower = path.toLowerCase(Locale.ROOT);
        return lower.endsWith("." + extFilter);
    }

    private static boolean matchesName(String path, String nameFilter) {
        if (nameFilter == null || nameFilter.isEmpty()) return true;
        return path.toLowerCase(Locale.ROOT).contains(nameFilter);
    }

    private static int compareTreeOrder(WorkspaceItem a, WorkspaceItem b) {
        String ap = a.getPath();
        String bp = b.getPath();
        String[] as = ap.split("/");
        String[] bs = bp.split("/");
        int max = Math.min(as.length, bs.length);
        for (int i = 0; i < max; i++) {
            boolean aLast = (i == as.length - 1);
            boolean bLast = (i == bs.length - 1);
            if (aLast && bLast) {
                int typeCmp = typeRank(a.getType()) - typeRank(b.getType());
                if (typeCmp != 0) return typeCmp;
                return as[i].compareToIgnoreCase(bs[i]);
            }
            if (aLast != bLast) {
                // item no nivel atual vs item dentro de subpasta: pasta/subtree antes do arquivo no mesmo nivel? 
                // compara como se o item atual fosse "terminal" naquele nivel.
                if (aLast) {
                    int typeCmp = typeRank(a.getType()) - typeRank("folder");
                    if (typeCmp != 0) return typeCmp;
                    return as[i].compareToIgnoreCase(bs[i]);
                } else {
                    int typeCmp = typeRank("folder") - typeRank(b.getType());
                    if (typeCmp != 0) return typeCmp;
                    return as[i].compareToIgnoreCase(bs[i]);
                }
            }
            int cmp = as[i].compareToIgnoreCase(bs[i]);
            if (cmp != 0) return cmp;
        }
        return ap.compareToIgnoreCase(bp);
    }

    private static int typeRank(String type) {
        // pasta antes de arquivo
        return "folder".equals(type) ? 0 : 1;
    }

    private static String renderLine(WorkspaceItem item, String basePath) {
        String path = item.getPath();
        String rel = path;
        if (basePath != null && !basePath.isEmpty()) {
            if (path.equals(basePath)) rel = path.substring(path.lastIndexOf('/') + 1);
            else if (path.startsWith(basePath + "/")) rel = path.substring(basePath.length() + 1);
        }
        int depth = rel.isEmpty() ? 0 : countChar(rel, '/');
        String indent = indent(depth);
        String name = rel.substring(rel.lastIndexOf('/') + 1);
        if (name.isEmpty()) name = rel;
        String icon = "folder".equals(item.getType()) ? "[DIR]" : "[FILE]";
        // Mostra nome indentado + caminho completo para o agente nao perder o path real.
        if ("folder".equals(item.getType())) {
            return indent + icon + " " + name + "/  (" + path + ")";
        }
        return indent + icon + " " + name + "  (" + path + ")";
    }

    private static int countChar(String s, char c) {
        int n = 0;
        for (int i = 0; i < s.length(); i++) if (s.charAt(i) == c) n++;
        return n;
    }

    private static String indent(int depth) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < depth; i++) sb.append("  ");
        return sb.toString();
    }
}
