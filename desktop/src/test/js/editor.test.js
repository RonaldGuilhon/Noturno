/* Testes do tokenizador do editor (executar: node desktop/src/test/js/editor.test.js) */
var assert = require('assert');
var editor = require('../../main/resources/editor/editor.js');

function cats(html) {
    var out = [];
    var re = /class="tok cat-([a-z]+)[^"]*">([^<]*)</g;
    var m;
    while ((m = re.exec(html)) !== null) out.push(m[1] + ':' + m[2]);
    return out;
}

function line(text, state, lang) {
    return editor.tokenizeLine(text, state || { m: 'n', q: '', doc: false }, lang || 'java');
}

// --- Java: categorias ---
var r = line('public class Foo { int x = 10; }');
assert.deepStrictEqual(cats(r.html), [
    'kw:public', 'kw:class', 'type:Foo', 'sep:{', 'prim:int', 'v:x',
    'op:=', 'num:10', 'sep:;', 'sep:}'
], 'categorias Java: ' + r.html);

// --- controle de fluxo e literais ---
r = line('if (ok) { return true; } else { break; }');
assert.deepStrictEqual(cats(r.html), [
    'ctrl:if', 'sep:(', 'v:ok', 'sep:)', 'sep:{', 'ctrl:return', 'lit:true', 'sep:;', 'sep:}',
    'ctrl:else', 'sep:{', 'ctrl:break', 'sep:;', 'sep:}'
], 'controle/literais: ' + r.html);

// --- anotacao ---
r = line('@Override public void run() {}');
assert.deepStrictEqual(cats(r.html), [
    'ann:@Override', 'kw:public', 'prim:void', 'fn:run', 'sep:(', 'sep:)', 'sep:{', 'sep:}'
], 'anotacao: ' + r.html);

// --- string nao deve destacar palavra reservada dentro ---
r = line('String s = "if for while class";');
var c = cats(r.html);
assert.ok(c.indexOf('str:"if for while class"') >= 0, 'string inteira: ' + c);
assert.ok(c.indexOf('kw:if') < 0 && c.indexOf('kw:for') < 0, 'nenhuma keyword dentro da string: ' + c);

// --- comentario de linha ---
r = line('int a = 1; // if else while');
c = cats(r.html);
assert.ok(c.indexOf('com:// if else while') >= 0, 'comentario de linha: ' + c);
assert.ok(c.indexOf('kw:if') < 0, 'keyword dentro de comentario nao aparece: ' + c);

// --- comentario de bloco entre linhas ---
r = line('/* if else');
assert.strictEqual(r.stateOut.m, 'c');
assert.deepStrictEqual(cats(r.html), ['com:/* if else']);
r = line('while */ class A', r.stateOut);
assert.deepStrictEqual(cats(r.html), ['com:while */', 'kw:class', 'type:A'], 'bloco fechado: ' + r.html);

// --- javadoc ---
r = line('/** doc if */');
assert.deepStrictEqual(cats(r.html), ['doc:/** doc if */'], 'javadoc: ' + r.html);

// --- text block Java ---
r = line('String s = """');
assert.strictEqual(r.stateOut.m, 't');
r = line('if for while', r.stateOut);
assert.deepStrictEqual(cats(r.html), ['str:if for while']);
r = line('"""; int y;', r.stateOut);
assert.deepStrictEqual(cats(r.html), ['str:"""', 'sep:;', 'prim:int', 'v:y', 'sep:;'], 'text block fim: ' + r.html);

// --- numeros com sufixo ---
r = line('long n = 10L; double d = 1.5e3;');
c = cats(r.html);
assert.ok(c.indexOf('num:10L') >= 0 && c.indexOf('num:1.5e3') >= 0, 'numeros: ' + c);

// --- Python ---
r = line('def soma(x): return True', null, 'python');
assert.deepStrictEqual(cats(r.html), ['mod:def', 'fn:soma', 'sep:(', 'v:x', 'sep:)', 'sep::', 'ctrl:return', 'lit:True']);

// --- falso positivo: palavra que contem keyword ---
r = line('interface Internet forEach()');
assert.deepStrictEqual(cats(r.html), ['kw:interface', 'type:Internet', 'fn:forEach', 'sep:(', 'sep:)'], 'sem falso positivo: ' + r.html);

// --- incremental: linha alterada invalida apenas o necessario ---
editor.invalidateCache();
var text = 'class A {\n    int x = 1;\n}\n';
var h1 = editor.highlightIncremental(text, 'java');
var h2 = editor.highlightIncremental(text, 'java');
assert.strictEqual(h1, h2);
var h3 = editor.highlightIncremental('class A {\n    int x = 2;\n}\n', 'java');
assert.ok(h3.indexOf('2') >= 0 && h3.indexOf('1') < 0, 'texto atualizado');

// --- dimming: palavra reservada sem documentacao ---
editor.setDocKeywords({ 'if': true });
editor.invalidateCache();
r = line('if for');
assert.ok(r.html.indexOf('tok-chip-off') >= 0, 'keyword sem doc fica apagada: ' + r.html);
assert.ok(/class="tok cat-ctrl tok-chip">if</.test(r.html), 'keyword documentada fica normal: ' + r.html);
editor.setDocKeywords(null);

// --- paleta Nocturne aplicada como padrao ---
assert.strictEqual(editor.DEFAULT_THEME.kw, '#C792EA');
assert.strictEqual(editor.DEFAULT_THEME.ctrl, '#C792EA');
assert.strictEqual(editor.DEFAULT_THEME.prim, '#F78C6C');
assert.strictEqual(editor.DEFAULT_THEME.num, '#F78C6C');
assert.strictEqual(editor.DEFAULT_THEME.mod, '#FFCB6B');
assert.strictEqual(editor.DEFAULT_THEME.ann, '#FFCB6B');
assert.strictEqual(editor.DEFAULT_THEME.str, '#C3E88D');
assert.strictEqual(editor.DEFAULT_THEME.chr, '#C3E88D');
assert.strictEqual(editor.DEFAULT_THEME.com, '#697098');
assert.strictEqual(editor.DEFAULT_THEME.type, '#82AAFF');
assert.strictEqual(editor.DEFAULT_THEME.fn, '#82AAFF');
assert.strictEqual(editor.DEFAULT_THEME.cnst, '#F07178');
r = line('public private class static final abstract synchronized volatile');
c = cats(r.html);
assert.deepStrictEqual(c, [
    'kw:public', 'kw:private', 'kw:class', 'kw:static', 'kw:final',
    'mod:abstract', 'mod:synchronized', 'mod:volatile'
], 'paleta por categoria: ' + c);

console.log('OK - todos os testes do editor passaram');
