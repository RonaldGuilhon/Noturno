package com.ide_llm.intelligence;

import com.github.javaparser.Range;
import com.github.javaparser.StaticJavaParser;
import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.ImportDeclaration;
import com.github.javaparser.ast.body.AnnotationDeclaration;
import com.github.javaparser.ast.body.BodyDeclaration;
import com.github.javaparser.ast.body.ClassOrInterfaceDeclaration;
import com.github.javaparser.ast.body.ConstructorDeclaration;
import com.github.javaparser.ast.body.EnumDeclaration;
import com.github.javaparser.ast.body.FieldDeclaration;
import com.github.javaparser.ast.body.MethodDeclaration;
import com.github.javaparser.ast.body.Parameter;
import com.github.javaparser.ast.body.TypeDeclaration;
import com.github.javaparser.ast.body.VariableDeclarator;
import com.github.javaparser.ast.expr.MethodCallExpr;
import com.github.javaparser.ast.type.ClassOrInterfaceType;
import com.ide_llm.intelligence.model.CodeSymbol;
import com.ide_llm.intelligence.model.FileAnalysis;
import org.springframework.stereotype.Component;

import java.util.Optional;

/**
 * Análise estática de Java com JavaParser: tipos, métodos, construtores, campos,
 * imports, herança/implementações e chamadas de método com linhas reais.
 */
@Component
public class JavaAnalyzer {

    private static final int MAX_CALLS_PER_FILE = 3000;

    public FileAnalysis analyze(String relativePath, String content, String hash) {
        FileAnalysis fa = new FileAnalysis(relativePath, "java");
        fa.hash = hash;
        try {
            CompilationUnit cu = StaticJavaParser.parse(content);

            for (ImportDeclaration imp : cu.getImports()) {
                fa.imports.add(imp.getNameAsString());
            }

            for (TypeDeclaration<?> td : cu.findAll(TypeDeclaration.class)) {
                addTypeSymbols(fa, td);
            }

            int calls = 0;
            for (MethodCallExpr call : cu.findAll(MethodCallExpr.class)) {
                if (calls >= MAX_CALLS_PER_FILE) break;
                String from = enclosingScope(call);
                int line = call.getRange().isPresent() ? call.getRange().get().begin.line : 0;
                fa.calls.add(new FileAnalysis.CallRef(from, call.getNameAsString(), line));
                calls++;
            }
        } catch (Throwable t) {
            // arquivo inválido ou recurso do parser não suportado: registra e segue
            fa.error = t.getClass().getSimpleName() + ": " + String.valueOf(t.getMessage());
        }
        return fa;
    }

    private void addTypeSymbols(FileAnalysis fa, TypeDeclaration<?> td) {
        String typeKind = "class";
        if (td instanceof ClassOrInterfaceDeclaration) {
            typeKind = ((ClassOrInterfaceDeclaration) td).isInterface() ? "interface" : "class";
        } else if (td instanceof EnumDeclaration) {
            typeKind = "enum";
        } else if (td instanceof AnnotationDeclaration) {
            typeKind = "annotation";
        }

        CodeSymbol typeSym = new CodeSymbol(fa.file, "type", td.getNameAsString(), 0, 0);
        typeSym.typeKind = typeKind;
        typeSym.signature = typeKind + " " + td.getNameAsString();
        applyRange(typeSym, td.getRange());

        if (td instanceof ClassOrInterfaceDeclaration) {
            ClassOrInterfaceDeclaration cid = (ClassOrInterfaceDeclaration) td;
            for (ClassOrInterfaceType t : cid.getExtendedTypes()) fa.extendsTypes.add(t.getNameAsString());
            for (ClassOrInterfaceType t : cid.getImplementedTypes()) fa.implementsTypes.add(t.getNameAsString());
            if (!cid.getExtendedTypes().isEmpty() || !cid.getImplementedTypes().isEmpty()) {
                StringBuilder sb = new StringBuilder(typeSym.signature);
                if (!cid.getExtendedTypes().isEmpty()) sb.append(" extends ").append(joinNames(cid.getExtendedTypes()));
                if (!cid.getImplementedTypes().isEmpty()) sb.append(" implements ").append(joinNames(cid.getImplementedTypes()));
                typeSym.signature = sb.toString();
            }
        } else if (td instanceof EnumDeclaration) {
            EnumDeclaration ed = (EnumDeclaration) td;
            for (ClassOrInterfaceType t : ed.getImplementedTypes()) fa.implementsTypes.add(t.getNameAsString());
        }
        fa.symbols.add(typeSym);

        for (BodyDeclaration<?> member : td.getMembers()) {
            if (member instanceof MethodDeclaration) {
                MethodDeclaration md = (MethodDeclaration) member;
                CodeSymbol s = new CodeSymbol(fa.file, "method", md.getNameAsString(), 0, 0);
                s.parent = td.getNameAsString();
                s.returnType = md.getTypeAsString();
                StringBuilder sig = new StringBuilder(md.getTypeAsString()).append(" ").append(md.getNameAsString()).append("(");
                boolean first = true;
                for (Parameter p : md.getParameters()) {
                    if (!first) sig.append(", ");
                    sig.append(p.getTypeAsString()).append(" ").append(p.getNameAsString());
                    s.params.add(p.getTypeAsString() + " " + p.getNameAsString());
                    first = false;
                }
                sig.append(")");
                s.signature = sig.toString();
                applyRange(s, md.getRange());
                fa.symbols.add(s);
            } else if (member instanceof ConstructorDeclaration) {
                ConstructorDeclaration cd = (ConstructorDeclaration) member;
                CodeSymbol s = new CodeSymbol(fa.file, "constructor", cd.getNameAsString(), 0, 0);
                s.parent = td.getNameAsString();
                StringBuilder sig = new StringBuilder(cd.getNameAsString()).append("(");
                boolean first = true;
                for (Parameter p : cd.getParameters()) {
                    if (!first) sig.append(", ");
                    sig.append(p.getTypeAsString()).append(" ").append(p.getNameAsString());
                    s.params.add(p.getTypeAsString() + " " + p.getNameAsString());
                    first = false;
                }
                sig.append(")");
                s.signature = sig.toString();
                applyRange(s, cd.getRange());
                fa.symbols.add(s);
            } else if (member instanceof FieldDeclaration) {
                FieldDeclaration fd = (FieldDeclaration) member;
                for (VariableDeclarator v : fd.getVariables()) {
                    CodeSymbol s = new CodeSymbol(fa.file, "field", v.getNameAsString(), 0, 0);
                    s.parent = td.getNameAsString();
                    s.returnType = v.getTypeAsString();
                    s.signature = v.getTypeAsString() + " " + v.getNameAsString();
                    applyRange(s, v.getRange());
                    fa.symbols.add(s);
                }
            }
        }
    }

    private static void applyRange(CodeSymbol s, Optional<Range> range) {
        if (range != null && range.isPresent()) {
            s.startLine = range.get().begin.line;
            s.endLine = range.get().end.line;
        }
    }

    private static String joinNames(Iterable<ClassOrInterfaceType> types) {
        StringBuilder sb = new StringBuilder();
        for (ClassOrInterfaceType t : types) {
            if (sb.length() > 0) sb.append(", ");
            sb.append(t.getNameAsString());
        }
        return sb.toString();
    }

    private static String enclosingScope(MethodCallExpr call) {
        String method = "<top>";
        String type = "";
        Optional<MethodDeclaration> md = call.findAncestor(MethodDeclaration.class);
        if (md.isPresent()) {
            method = md.get().getNameAsString();
            Optional<TypeDeclaration> td = md.get().findAncestor(TypeDeclaration.class);
            if (td.isPresent()) type = td.get().getNameAsString();
        } else {
            Optional<ConstructorDeclaration> cd = call.findAncestor(ConstructorDeclaration.class);
            if (cd.isPresent()) {
                method = cd.get().getNameAsString();
                Optional<TypeDeclaration> td = cd.get().findAncestor(TypeDeclaration.class);
                if (td.isPresent()) type = td.get().getNameAsString();
            }
        }
        return type.isEmpty() ? method : type + "#" + method;
    }
}
