package com.noturno.service;

import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

/**
 * Gera diff unificado (estilo git) entre o conteudo antigo e o novo.
 * Implementacao Java 8 com LCS; para arquivos muito grandes cai em um diff simples.
 */
@Service
public class FileDiffService {

    private static final int CONTEXT = 3;
    /** Limite de celulas da matriz LCS (evita consumo excessivo de memoria). */
    private static final long MAX_LCS_CELLS = 4000000L;

    public static class DiffResult {
        public final String text;
        public final int additions;
        public final int deletions;

        public DiffResult(String text, int additions, int deletions) {
            this.text = text;
            this.additions = additions;
            this.deletions = deletions;
        }

        public boolean isEmpty() {
            return additions == 0 && deletions == 0;
        }
    }

    private static class Op {
        final char type; // ' ' igual, '-' removida, '+' adicionada
        final String line;

        Op(char type, String line) {
            this.type = type;
            this.line = line;
        }
    }

    public DiffResult unifiedDiff(String oldText, String newText, String fileName) {
        String[] a = splitLines(oldText);
        String[] b = splitLines(newText);
        List<Op> ops = diffOps(a, b);

        int additions = 0;
        int deletions = 0;
        for (Op op : ops) {
            if (op.type == '+') additions++;
            else if (op.type == '-') deletions++;
        }
        if (additions == 0 && deletions == 0) return new DiffResult("", 0, 0);

        // Posicao (linhas antigas/novas consumidas) antes de cada operacao.
        int[] oldBefore = new int[ops.size() + 1];
        int[] newBefore = new int[ops.size() + 1];
        int oldCount = 0;
        int newCount = 0;
        for (int i = 0; i < ops.size(); i++) {
            oldBefore[i] = oldCount;
            newBefore[i] = newCount;
            Op op = ops.get(i);
            if (op.type != '+') oldCount++;
            if (op.type != '-') newCount++;
        }
        oldBefore[ops.size()] = oldCount;
        newBefore[ops.size()] = newCount;

        StringBuilder sb = new StringBuilder();
        sb.append("--- a/").append(fileName == null ? "arquivo" : fileName).append('\n');
        sb.append("+++ b/").append(fileName == null ? "arquivo" : fileName).append('\n');

        int i = 0;
        while (i < ops.size()) {
            // proxima alteracao
            while (i < ops.size() && ops.get(i).type == ' ') i++;
            if (i >= ops.size()) break;

            int start = Math.max(0, i - CONTEXT);
            int lastChange = i;
            int j = i;
            while (j < ops.size()) {
                if (ops.get(j).type != ' ') {
                    lastChange = j;
                } else if (j - lastChange > 2 * CONTEXT) {
                    break;
                }
                j++;
            }
            int end = Math.min(ops.size(), lastChange + CONTEXT + 1);

            int oldStart = oldBefore[start];
            int newStart = newBefore[start];
            int oldLen = oldBefore[end] - oldStart;
            int newLen = newBefore[end] - newStart;

            sb.append("@@ -").append(range(oldStart, oldLen))
                    .append(" +").append(range(newStart, newLen)).append(" @@\n");
            for (int k = start; k < end; k++) {
                Op op = ops.get(k);
                sb.append(op.type).append(op.line).append('\n');
            }
            i = end;
        }
        return new DiffResult(sb.toString(), additions, deletions);
    }

    private String range(int start, int len) {
        // Padrao do diff unificado: linha inicial 1-based; quando o intervalo e vazio,
        // usa a linha anterior a insercao.
        if (len == 0) return (start) + ",0";
        return (start + 1) + "," + len;
    }

    private String[] splitLines(String text) {
        if (text == null || text.isEmpty()) return new String[0];
        return text.replace("\r\n", "\n").replace("\r", "\n").split("\n", -1);
    }

    private List<Op> diffOps(String[] a, String[] b) {
        int prefix = 0;
        while (prefix < a.length && prefix < b.length && a[prefix].equals(b[prefix])) prefix++;
        int suffix = 0;
        while (suffix < a.length - prefix && suffix < b.length - prefix
                && a[a.length - 1 - suffix].equals(b[b.length - 1 - suffix])) suffix++;

        List<Op> ops = new ArrayList<Op>();
        for (int i = 0; i < prefix; i++) ops.add(new Op(' ', a[i]));

        int n = a.length - prefix - suffix;
        int m = b.length - prefix - suffix;

        if ((long) n * m > MAX_LCS_CELLS) {
            // Arquivo grande: diff grosseiro (remove bloco e adiciona bloco).
            for (int i = 0; i < n; i++) ops.add(new Op('-', a[prefix + i]));
            for (int i = 0; i < m; i++) ops.add(new Op('+', b[prefix + i]));
        } else if (n > 0 || m > 0) {
            int[][] lcs = new int[n + 1][m + 1];
            for (int i = n - 1; i >= 0; i--) {
                for (int j = m - 1; j >= 0; j--) {
                    if (a[prefix + i].equals(b[prefix + j])) {
                        lcs[i][j] = lcs[i + 1][j + 1] + 1;
                    } else {
                        lcs[i][j] = Math.max(lcs[i + 1][j], lcs[i][j + 1]);
                    }
                }
            }
            int i = 0;
            int j = 0;
            while (i < n && j < m) {
                if (a[prefix + i].equals(b[prefix + j])) {
                    ops.add(new Op(' ', a[prefix + i]));
                    i++;
                    j++;
                } else if (lcs[i + 1][j] >= lcs[i][j + 1]) {
                    ops.add(new Op('-', a[prefix + i]));
                    i++;
                } else {
                    ops.add(new Op('+', b[prefix + j]));
                    j++;
                }
            }
            while (i < n) ops.add(new Op('-', a[prefix + i++]));
            while (j < m) ops.add(new Op('+', b[prefix + j++]));
        }

        for (int i = a.length - suffix; i < a.length; i++) ops.add(new Op(' ', a[i]));
        return ops;
    }
}
