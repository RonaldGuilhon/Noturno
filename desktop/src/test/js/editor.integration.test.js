/* Teste de integracao do editor: tema aplicado, textarea transparente e Ctrl+clique.
   Executar: node desktop/src/test/js/editor.integration.test.js */
var assert = require('assert');

// ---- mocks minimos de DOM (suficientes para o editor.js) ----
function makeStyle() {
    return { cssText: '', display: '', left: '', top: '', width: '', height: '' };
}
function makeEl(tag) {
    var listeners = {};
    return {
        tagName: tag,
        id: '',
        className: tag === 'textarea' ? 'plain' : '',
        style: makeStyle(),
        value: '',
        innerHTML: '',
        textContent: '',
        offsetWidth: 400,
        offsetHeight: 150,
        selectionStart: 0,
        selectionEnd: 0,
        clientHeight: 400,
        scrollLeft: 0,
        scrollTop: 0,
        children: [],
        listeners: listeners,
        addEventListener: function (type, fn) {
            (listeners[type] = listeners[type] || []).push(fn);
        },
        appendChild: function (child) { this.children.push(child); return child; },
        removeChild: function (child) {
            var i = this.children.indexOf(child);
            if (i >= 0) this.children.splice(i, 1);
        },
        getBoundingClientRect: function () {
            var len = (this.textContent || '').length;
            return { left: 100, top: 50, width: Math.max(65, len * 6.5), height: 20 };
        },
        focus: function () { },
        setSelectionRange: function (s, e) { this.selectionStart = s; this.selectionEnd = e; },
        fire: function (type, ev) {
            var arr = listeners[type] || [];
            for (var i = 0; i < arr.length; i++) arr[i](ev);
        }
    };
}

var els = {
    ta: makeEl('textarea'),
    code: makeEl('code'),
    gutter: makeEl('div'),
    hl: makeEl('pre')
};
var head = makeEl('head');
var body = makeEl('body');
var docListeners = {};
global.document = {
    head: head,
    body: body,
    getElementById: function (id) {
        if (id === 'tipClose' || id === 'tipCopy' || id === 'tipBody') return null;
        return els[id] || null;
    },
    createElement: function (tag) { return makeEl(tag); },
    addEventListener: function (type, fn) {
        (docListeners[type] = docListeners[type] || []).push(fn);
    }
};
global.window = { innerWidth: 1000, innerHeight: 800 };

// Carrega o modulo DEPOIS dos mocks: initEditor() roda durante o require.
var editor = require('../../main/resources/editor/editor.js');

var clicks = [];
editor.javaBridge = {
    onTextChanged: function () { },
    onSelectionChanged: function () { },
    onHover: function () { },
    onComplete: function () { },
    onKeywordDocs: function () { },
    copyText: function () { },
    onKeywordClick: function (token, x, y) { clicks.push({ token: token, x: x, y: y }); }
};

// ---- 1. tema padrao Nocturne injetado no <style> ----
editor.__setTheme({});
var styleEl = null;
for (var i = 0; i < head.children.length; i++) {
    if (head.children[i].id === 'syntaxTheme') styleEl = head.children[i];
}
assert.ok(styleEl, 'style de tema criado');
assert.ok(styleEl.innerHTML.indexOf('.cat-kw{color:#C792EA;}') >= 0, 'kw Nocturne: ' + styleEl.innerHTML);
assert.ok(styleEl.innerHTML.indexOf('.cat-prim{color:#F78C6C;}') >= 0, 'prim Nocturne');
assert.ok(styleEl.innerHTML.indexOf('.cat-mod{color:#FFCB6B;}') >= 0, 'mod Nocturne');
assert.ok(styleEl.innerHTML.indexOf('.cat-const'.replace('const', 'cnst') + '{color:#F07178;}') >= 0, 'cnst Nocturne');

// ---- 2. textarea nao pode sobrepor o realce ----
editor.__setLang('java');
editor.__setText('public class Foo {}');
assert.strictEqual(els.ta.className, '', 'textarea deve ser transparente apos renderizar');
assert.ok(els.code.innerHTML.indexOf('cat-kw') >= 0, 'realce gerado no #code');

// ---- 3. Ctrl+clique abre a doc da palavra reservada ----
var w = 6.5;
function pointAt(col, line) {
    return { clientX: 100 + 14 + (col + 0.4) * w, clientY: 50 + 12 + line * 20 + 10 };
}
var p = pointAt(7, 0); // "class" comeca na coluna 7 de "public class Foo {}"
var ev = { ctrlKey: true, clientX: p.clientX, clientY: p.clientY, preventDefault: function () { this.prevented = true; } };
els.ta.fire('mousedown', ev);
assert.strictEqual(ev.prevented, true, 'mousedown com ctrl foi consumido');
assert.strictEqual(clicks.length, 1, 'onKeywordClick chamado uma vez: ' + JSON.stringify(clicks));
assert.strictEqual(clicks[0].token, 'class', 'token clicado: ' + clicks[0].token);
assert.strictEqual(editor.__curHoverToken, 'class', 'token atual para o tooltip');

// ---- 4. clique normal (sem ctrl) nao abre doc ----
ev = { ctrlKey: false, clientX: p.clientX, clientY: p.clientY, preventDefault: function () { this.prevented = true; } };
els.ta.fire('mousedown', ev);
assert.strictEqual(clicks.length, 1, 'clique sem ctrl nao chama onKeywordClick');

// ---- 5. Ctrl+clique em identificador comum nao abre doc ----
p = pointAt(13, 0); // "Foo"
ev = { ctrlKey: true, clientX: p.clientX, clientY: p.clientY, preventDefault: function () { this.prevented = true; } };
els.ta.fire('mousedown', ev);
assert.strictEqual(clicks.length, 1, 'identificador comum nao e card');

// ---- 6. mousemove durante a requisicao nao troca o token fixado ----
els.ta.fire('mousemove', { clientX: pointAt(13, 0).clientX, clientY: pointAt(13, 0).clientY });
assert.strictEqual(editor.__curHoverToken, 'class', 'token permanece fixado apos mousemove');

// ---- 7. __showHover exibe o tooltip para o token clicado ----
editor.__showHover('class', '<div>documentacao</div>', p.clientX, p.clientY);
var tip = null;
for (i = 0; i < body.children.length; i++) {
    if (body.children[i].id === 'hoverTip') tip = body.children[i];
}
assert.ok(tip, 'tooltip criado');
assert.strictEqual(tip.style.display, 'block', 'tooltip visivel');
assert.ok(tip.innerHTML.indexOf('Copiar') >= 0 && tip.innerHTML.indexOf('Fechar') >= 0, 'acoes do tooltip');
editor.__hideHover();
assert.strictEqual(tip.style.display, 'none', 'tooltip fecha');

// ---- 8. __getCaretInfo informa a linha real da selecao (4 campos) ----
var many = [];
for (var n = 1; n <= 70; n++) many.push('linha ' + n);
editor.__setText(many.join('\n'));
var startOf49 = many.slice(0, 48).join('\n').length + 1;
var endOf62 = many.slice(0, 62).join('\n').length;
els.ta.setSelectionRange(startOf49, endOf62);
var caret = editor.__getCaretInfo().split('|');
assert.strictEqual(caret.length, 4, '__getCaretInfo retorna 4 campos (linha|col|linha|col)');
assert.strictEqual(caret[0], '49', 'linha inicial da selecao e 49');
assert.strictEqual(caret[2], '62', 'linha final da selecao e 62');

console.log('OK - integracao do editor passou');
