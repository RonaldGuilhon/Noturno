/*
 * Noturno editor: realce de sintaxe (SyntaxHighlighter), autocomplete e
 * tooltip de documentacao. Sem dependencias; compativel com o WebKit do JavaFX 8.
 */
(function (global) {
    'use strict';

    // ===================== LanguageSyntaxDefinition =====================

    function toSet(s) {
        var o = {}, a = String(s || '').split(/\s+/);
        for (var i = 0; i < a.length; i++) { if (a[i]) o[a[i].toLowerCase()] = 1; }
        return o;
    }

    var LANGS = {
        java: {
            // Paleta Nocturne: public/private/class/static/final sao "palavra reservada".
            // abstract/synchronized/volatile etc. sao "modificador" (cor diferente).
            kw: 'assert class const enum extends implements import instanceof interface new package super this record var goto public private protected static final',
            prim: 'boolean byte char double float int long short void',
            ctrl: 'if else for while do switch case default return break continue try catch finally throw throws yield',
            mod: 'abstract synchronized volatile transient native strictfp sealed permits',
            lit: 'true false null',
            line: ['//'], block: ['/*', '*/'], quotes: '"\'', triple: true, charQuote: "'"
        },
        python: {
            kw: 'and or not in is pass del',
            prim: 'int float str bool list dict tuple set bytes object',
            ctrl: 'if elif else for while break continue return try except finally raise with yield assert',
            mod: 'def class lambda global nonlocal import from as async await',
            lit: 'True False None',
            line: ['#'], block: null, quotes: '"\'', triple: true
        },
        javascript: {
            kw: 'of in',
            prim: 'var let const function class new this typeof instanceof void delete',
            ctrl: 'if else for while do switch case break continue return try catch finally throw',
            mod: 'async await yield import export from default extends super static get set',
            lit: 'true false null undefined',
            line: ['//'], block: ['/*', '*/'], quotes: '"\'`'
        },
        typescript: {
            kw: 'of in keyof readonly',
            prim: 'var let const function class new this typeof instanceof void delete number string boolean any unknown never',
            ctrl: 'if else for while do switch case break continue return try catch finally throw',
            mod: 'async await yield import export from default extends super static get set interface type enum namespace declare abstract implements',
            lit: 'true false null undefined',
            line: ['//'], block: ['/*', '*/'], quotes: '"\'`'
        },
        sql: {
            kw: 'select from where join left right inner outer on group by order insert into values update set delete create table alter drop and or not null as distinct limit offset having union all primary key foreign references index case when then end desc asc like between exists',
            prim: 'int integer varchar char text date timestamp decimal numeric boolean',
            ctrl: '',
            mod: 'begin commit rollback grant revoke',
            lit: 'true false null',
            line: ['--'], block: ['/*', '*/'], quotes: "'"
        },
        shell: {
            kw: 'if then else elif fi for while do done case esac function return export local in',
            prim: '',
            ctrl: 'break continue exit',
            mod: 'sudo source alias',
            lit: 'true false',
            line: ['#'], block: null, quotes: '"\''
        },
        json: {
            kw: '', prim: '', ctrl: '', mod: '', lit: 'true false null',
            line: [], block: ['/*', '*/'], quotes: '"'
        },
        xml: {
            kw: '', prim: '', ctrl: '', mod: '', lit: '',
            line: [], block: ['<!--', '-->'], quotes: '"\''
        },
        css: {
            kw: '', prim: '', ctrl: '', mod: '', lit: '',
            line: [], block: ['/*', '*/'], quotes: '"\''
        },
        yaml: {
            kw: '', prim: '', ctrl: '', mod: '', lit: 'true false null yes no on off',
            line: ['#'], block: null, quotes: '"\''
        },
        properties: {
            kw: '', prim: '', ctrl: '', mod: '', lit: 'true false',
            line: ['#', '!'], block: null, quotes: ''
        },
        markdown: {
            kw: '', prim: '', ctrl: '', mod: '', lit: '',
            line: [], block: ['<!--', '-->'], quotes: ''
        },
        plain: {
            kw: '', prim: '', ctrl: '', mod: '', lit: '',
            line: [], block: null, quotes: ''
        }
    };

    for (var lk in LANGS) {
        if (!LANGS.hasOwnProperty(lk)) continue;
        var ld = LANGS[lk];
        ld.kwSet = toSet(ld.kw);
        ld.primSet = toSet(ld.prim);
        ld.ctrlSet = toSet(ld.ctrl);
        ld.modSet = toSet(ld.mod);
        ld.litSet = toSet(ld.lit);
    }

    // ===================== SyntaxColorTheme (defaults) =====================

    // Tema Nocturne (paleta fornecida). Categorias nao especificadas seguem a mesma familia.
    var DEFAULT_THEME = {
        kw: '#C792EA', prim: '#F78C6C', ctrl: '#C792EA', mod: '#FFCB6B',
        lit: '#C792EA', ann: '#FFCB6B', str: '#C3E88D', chr: '#C3E88D',
        num: '#F78C6C', com: '#697098', doc: '#697098', type: '#82AAFF',
        fn: '#82AAFF', v: '#A6ACCD', cnst: '#F07178', op: '#89DDFF', sep: '#A6ACCD'
    };

    var theme = {};
    for (var tk in DEFAULT_THEME) { if (DEFAULT_THEME.hasOwnProperty(tk)) theme[tk] = DEFAULT_THEME[tk]; }
    var docKws = null; // null = desconhecido; objeto = palavras documentadas

    var CHIP = { kw: 1, prim: 1, ctrl: 1, mod: 1, lit: 1, ann: 1 };

    // ===================== SyntaxHighlighter =====================

    function escHtml(s) {
        return String(s == null ? '' : s)
            .replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;');
    }

    function startsWithAt(s, i, sub) {
        return sub && s.substr(i, sub.length) === sub;
    }

    /**
     * Tokeniza UMA linha mantendo o estado lexico entre linhas.
     * stateIn/stateOut: {m:'n'|'c'|'s'|'t', q:quote, doc:boolean}
     */
    function tokenizeLine(line, stateIn, lang) {
        var def = LANGS[lang] || LANGS.plain;
        var st = { m: stateIn.m || 'n', q: stateIn.q || '', doc: !!stateIn.doc };
        var stateBefore = { m: st.m, q: st.q, doc: st.doc };
        var html = '';
        var i = 0, n = line.length;
        var prevDot = false, staticFinal = false;

        function span(cat, text, word) {
            if (!text) return;
            var cls = 'tok cat-' + cat;
            if (CHIP[cat]) {
                cls += ' tok-chip';
                if (docKws && word && !docKws[String(word).toLowerCase()]) cls += ' tok-chip-off';
            }
            html += '<span class="' + cls + '">' + escHtml(text) + '</span>';
        }

        while (i < n) {
            if (st.m === 'c') {
                var closeMark = def.block ? def.block[1] : '*/';
                var close = line.indexOf(closeMark, i);
                if (close < 0) {
                    span(st.doc ? 'doc' : 'com', line.substring(i));
                    i = n;
                } else {
                    span(st.doc ? 'doc' : 'com', line.substring(i, close + closeMark.length));
                    i = close + closeMark.length;
                    st.m = 'n'; st.doc = false;
                }
                continue;
            }
            if (st.m === 't') {
                var tripleEnd = line.indexOf(st.q + st.q + st.q, i);
                if (tripleEnd < 0) {
                    span('str', line.substring(i));
                    i = n;
                } else {
                    span('str', line.substring(i, tripleEnd + 3));
                    i = tripleEnd + 3;
                    st.m = 'n'; st.q = '';
                }
                continue;
            }

            var c = line.charAt(i);

            // comentario de linha
            var isLine = false;
            if (def.line) {
                for (var li = 0; li < def.line.length; li++) {
                    if (startsWithAt(line, i, def.line[li])) { isLine = true; break; }
                }
            }
            if (isLine) { span('com', line.substring(i)); i = n; continue; }

            // comentario de bloco
            if (def.block && startsWithAt(line, i, def.block[0])) {
                st.m = 'c';
                st.doc = def.block[0] === '/*' && startsWithAt(line, i, '/**');
                continue;
            }

            // strings / text blocks
            if (def.quotes && def.quotes.indexOf(c) >= 0) {
                if (def.triple && startsWithAt(line, i, c + c + c)) {
                    st.m = 't'; st.q = c;
                    span('str', c + c + c);
                    i += 3;
                } else {
                    var sj = i + 1, sesc = false;
                    while (sj < n) {
                        var scc = line.charAt(sj);
                        if (sesc) { sesc = false; sj++; continue; }
                        if (scc === '\\') { sesc = true; sj++; continue; }
                        if (scc === c) { sj++; break; }
                        sj++;
                    }
                    span(c === def.charQuote ? 'chr' : 'str', line.substring(i, sj));
                    i = sj;
                }
                continue;
            }

            // anotacao @Nome
            if (c === '@' && /[A-Za-z_]/.test(line.charAt(i + 1))) {
                var ak = i + 2;
                while (ak < n && /[A-Za-z0-9_]/.test(line.charAt(ak))) ak++;
                span('ann', line.substring(i, ak), line.substring(i + 1, ak));
                i = ak; prevDot = false;
                continue;
            }

            // numero
            if (/[0-9]/.test(c) || (c === '.' && /[0-9]/.test(line.charAt(i + 1)) && !prevDot)) {
                var nk = i + 1;
                while (nk < n) {
                    var nc = line.charAt(nk);
                    if (/[0-9a-fA-FxXbB._]/.test(nc)) { nk++; continue; }
                    if ((nc === 'e' || nc === 'E') && /[0-9+\-]/.test(line.charAt(nk + 1))) { nk += 2; continue; }
                    if (/[lLfFdD]/.test(nc)) { nk++; }
                    break;
                }
                span('num', line.substring(i, nk));
                i = nk; prevDot = false;
                continue;
            }

            // identificador
            if (/[A-Za-z_$]/.test(c)) {
                var wk = i + 1;
                while (wk < n && /[A-Za-z0-9_$]/.test(line.charAt(wk))) wk++;
                var w = line.substring(i, wk);
                var lw = w.toLowerCase();
                var cat = '';
                if (def.primSet[lw]) cat = 'prim';
                else if (def.ctrlSet[lw]) cat = 'ctrl';
                else if (def.modSet[lw]) cat = 'mod';
                else if (def.litSet[lw]) cat = 'lit';
                else if (def.kwSet[lw]) cat = 'kw';
                if ((cat === 'mod' || cat === 'kw') && (lw === 'static' || lw === 'final')) staticFinal = true;
                if (!cat) {
                    var mk = wk;
                    while (mk < n && /\s/.test(line.charAt(mk))) mk++;
                    var next = line.charAt(mk);
                    if (next === '(') cat = 'fn';
                    else if (/[A-Z]/.test(w.charAt(0))) cat = 'type';
                    else if (/^[A-Z][A-Z0-9_]*$/.test(w) && (staticFinal || prevDot)) cat = 'cnst';
                    else cat = 'v';
                }
                span(cat, w, w);
                prevDot = false;
                i = wk;
                continue;
            }

            // separadores e delimitadores
            if (/[(){}\[\];,.:]/.test(c)) {
                if (c === ':' && line.charAt(i + 1) === ':') {
                    span('op', '::');
                    prevDot = false;
                    i += 2;
                    continue;
                }
                span('sep', c);
                prevDot = c === '.';
                i++;
                continue;
            }

            // espaco em branco (mantem alinhamento com o textarea)
            if (/\s/.test(c)) { html += c; i++; continue; }

            // operadores
            var three = line.substr(i, 3), two = line.substr(i, 2), op = c;
            if (/^(===|!==|>>>|\.\.\.)$/.test(three)) op = three;
            else if (/^(\+\+|--|==|!=|<=|>=|&&|\|\||\+=|-=|\*=|\/=|%=|->|::|<<|>>)$/.test(two)) op = two;
            span('op', op);
            prevDot = false;
            i += op.length;
        }

        // strings normais terminam na propria linha
        return { html: html, stateIn: stateBefore, stateOut: { m: st.m, q: st.q, doc: st.doc } };
    }

    // ---- cache incremental por linha ----
    var lineCache = [];
    var cacheLang = null;

    function invalidateCache() { lineCache = []; cacheLang = null; }

    function sameState(a, b) {
        return a && b && a.m === b.m && a.q === b.q && a.doc === b.doc;
    }

    function highlightIncremental(text, lang) {
        if (lang !== cacheLang) { cacheLang = lang; lineCache = []; }
        var lines = String(text == null ? '' : text).split('\n');
        var state = { m: 'n', q: '', doc: false };
        var out = new Array(lines.length);
        for (var i = 0; i < lines.length; i++) {
            var cached = lineCache[i];
            if (cached && cached.text === lines[i] && sameState(cached.stateIn, state)) {
                out[i] = cached.html;
                state = cached.stateOut;
            } else {
                var r = tokenizeLine(lines[i], state, lang);
                lineCache[i] = { text: lines[i], stateIn: state, html: r.html, stateOut: r.stateOut };
                out[i] = r.html;
                state = r.stateOut;
            }
        }
        lineCache.length = lines.length;
        return out.join('\n');
    }

    // ===================== EditorSyntaxIntegration =====================

    function initEditor() {
        var ta = document.getElementById('ta');
        var code = document.getElementById('code');
        var gutter = document.getElementById('gutter');
        var hl = document.getElementById('hl');
        var lang = global.__initialLang || 'plain';

        function applyTheme() {
            var el = document.getElementById('syntaxTheme');
            if (!el) {
                el = document.createElement('style');
                el.id = 'syntaxTheme';
                document.head.appendChild(el);
            }
            var css = '';
            for (var k in theme) {
                if (!theme.hasOwnProperty(k)) continue;
                var v = theme[k];
                if (v) css += '.cat-' + k + '{color:' + v + ';}';
            }
            el.innerHTML = css;
        }

        global.__setTheme = function (obj) {
            theme = {};
            var k;
            for (k in DEFAULT_THEME) { if (DEFAULT_THEME.hasOwnProperty(k)) theme[k] = DEFAULT_THEME[k]; }
            if (obj) { for (k in obj) { if (obj.hasOwnProperty(k)) theme[k] = obj[k]; } }
            applyTheme();
            invalidateCache();
            render();
        };

        global.__setDocKeywords = function (list) {
            docKws = {};
            if (list) { for (var i = 0; i < list.length; i++) docKws[String(list[i]).toLowerCase()] = true; }
            invalidateCache();
            render();
        };

        applyTheme();

        // ---- combinacao de teclas
        var ctrlDown = false;
        document.addEventListener('keydown', function (e) {
            if (e.key === 'Control' || e.keyCode === 17) ctrlDown = true;
        });
        document.addEventListener('keyup', function (e) {
            if (e.key === 'Control' || e.keyCode === 17) ctrlDown = false;
        });

        function nums(t) {
            var count = String(t || '').split('\n').length;
            if (count < 1) count = 1;
            var out = '';
            for (var i = 1; i <= count; i++) out += String(i) + (i < count ? '\n' : '');
            gutter.textContent = out;
        }

        function syncScroll() {
            gutter.scrollTop = ta.scrollTop;
            hl.scrollTop = ta.scrollTop;
            hl.scrollLeft = ta.scrollLeft;
        }

        function render() {
            try {
                var t = ta.value || '';
                // O realce fica em #hl; o textarea precisa ser transparente,
                // senao o texto simples por cima esconde todas as cores.
                if (ta.className) ta.className = '';
                nums(t);
                code.innerHTML = highlightIncremental(t, lang) + '\n';
                syncScroll();
                notify();
            } catch (e) {
                try {
                    var t2 = ta.value || '';
                    nums(t2);
                    code.textContent = t2;
                    syncScroll();
                    notify();
                } catch (ignored) { }
            }
        }

        function caretPos() {
            var v = ta.value || '';
            var p = ta.selectionStart || 0;
            var before = v.substring(0, p);
            var lines = before.split('\n');
            return { line: lines.length, col: lines[lines.length - 1].length + 1 };
        }

        function notify() {
            try {
                if (!global.javaBridge) return;
                var p = caretPos();
                global.javaBridge.onTextChanged(ta.value || '', p.line, p.col);
                var sel = (ta.value || '').substring(ta.selectionStart || 0, ta.selectionEnd || 0);
                global.javaBridge.onSelectionChanged(sel, p.line, p.col);
            } catch (e) { }
        }

        // ---- API exposta ao Java
        global.__setText = function (t) {
            try {
                ta.value = (t == null ? '' : String(t));
                invalidateCache();
                render();
                ta.scrollTop = 0; ta.scrollLeft = 0; syncScroll();
            } catch (e) {
                ta.value = (t == null ? '' : String(t));
                ta.className = 'plain';
                nums(ta.value);
                code.textContent = ta.value;
            }
        };
        global.__getText = function () { return ta.value || ''; };
        global.__getSelection = function () {
            try { return (ta.value || '').substring(ta.selectionStart || 0, ta.selectionEnd || 0); } catch (e) { return ''; }
        };
        /** Posicao do caret e da selecao em linhas/colunas 1-based (para status bar e acoes rapidas). */
        global.__getCaretInfo = function () {
            try {
                var v = ta.value || '';
                var s = ta.selectionStart || 0, e = ta.selectionEnd || 0;
                function pos(n) {
                    var before = v.substring(0, n).split('\n');
                    return before.length + '|' + (before[before.length - 1].length + 1);
                }
                return pos(s) + '|' + pos(e);
            } catch (err) { return '1|1|1|1'; }
        };
        global.__setLang = function (l) {
            lang = l || 'plain';
            document.body.className = 'lang-' + lang;
            invalidateCache();
            render();
            requestKeywordDocs();
        };
        global.__gotoLine = function (n) {
            try {
                n = Math.max(1, parseInt(n, 10) || 1);
                var lines = (ta.value || '').split('\n');
                var pos = 0;
                for (var i = 0; i < n - 1 && i < lines.length; i++) pos += lines[i].length + 1;
                var end = pos + (lines[n - 1] ? lines[n - 1].length : 0);
                ta.focus();
                try { ta.setSelectionRange(pos, end); } catch (e) { }
                var lh = 20, h = ta.clientHeight || 400;
                ta.scrollTop = Math.max(0, (n - 1) * lh - h / 2 + lh);
                syncScroll();
                notify();
            } catch (e) { }
        };
        global.__insertText = function (t) {
            var s = ta.selectionStart || 0, e = ta.selectionEnd || 0, v = ta.value || '';
            var ins = (t == null ? '' : String(t));
            ta.value = v.substring(0, s) + ins + v.substring(e);
            ta.selectionStart = ta.selectionEnd = s + ins.length;
            render();
        };

        // ---- palavras reservadas documentadas
        function chipWords() {
            var d = LANGS[lang] || LANGS.plain;
            var src = [d.kw, d.prim, d.ctrl, d.mod, d.lit];
            var out = [];
            for (var i = 0; i < src.length; i++) {
                var a = String(src[i] || '').split(/\s+/);
                for (var j = 0; j < a.length; j++) if (a[j]) out.push(a[j]);
            }
            return out.join('|');
        }
        function requestKeywordDocs() {
            try {
                if (global.javaBridge && global.javaBridge.onKeywordDocs) global.javaBridge.onKeywordDocs(chipWords());
            } catch (e) { }
        }

        // ---- metricas (monospace) para mapear clique -> token
        var acW = 0;
        function acCharW() {
            if (acW) return acW;
            try {
                var s = document.createElement('span');
                // Mede a MESMA fonte do textarea. Uma fonte hardcoded (Consolas 13px)
                // pode divergir no WebView e fazer o clique cair na palavra errada.
                var family = 'Consolas,monospace', size = '13px';
                if (window.getComputedStyle) {
                    var cs = window.getComputedStyle(ta);
                    if (cs && cs.fontFamily) family = cs.fontFamily;
                    if (cs && cs.fontSize) size = cs.fontSize;
                }
                s.style.cssText = 'position:absolute;visibility:hidden;white-space:pre;'
                    + 'font-family:' + family + ';font-size:' + size + ';';
                s.textContent = 'MMMMMMMMMM';
                document.body.appendChild(s);
                acW = (s.getBoundingClientRect().width || 65) / 10;
                document.body.removeChild(s);
            } catch (e) { }
            return acW || 6.5;
        }
        function visualWidth(line, upto) {
            var v = 0;
            for (var i = 0; i < upto && i < line.length; i++) {
                v += line.charAt(i) === '\t' ? (4 - (v % 4)) : 1;
            }
            return v;
        }
        function charIndexForCol(line, col) {
            var idx = 0, v = 0;
            while (idx < line.length && v < col) {
                v += line.charAt(idx) === '\t' ? (4 - (v % 4)) : 1;
                idx++;
            }
            return idx;
        }
        function indexFromPoint(cx, cy) {
            try {
                var r = ta.getBoundingClientRect();
                var lh = 20, pl = 14, pt = 12, w = acCharW();
                var x = cx - r.left - pl + ta.scrollLeft;
                var y = cy - r.top - pt + ta.scrollTop;
                if (x < -2 || y < -2) return -1;
                var line = Math.floor(y / lh);
                var col = Math.floor(x / w);
                var lines = (ta.value || '').split('\n');
                if (line < 0 || line >= lines.length) return -1;
                if (col < 0) col = 0;
                var ci = charIndexForCol(lines[line], col);
                if (ci > lines[line].length) ci = lines[line].length;
                var idx = 0;
                for (var i = 0; i < line; i++) idx += lines[i].length + 1;
                return idx + ci;
            } catch (e) { return -1; }
        }
        function tokenAtPoint(cx, cy) {
            var v = ta.value || '';
            var idx = indexFromPoint(cx, cy);
            if (idx < 0) return null;
            // Ponto nao faz parte da palavra: em super.getEM o alvo e so o
            // segmento sob o cursor (super ou getEM), nunca a cadeia inteira.
            var s = idx, e = idx;
            while (s > 0 && /[A-Za-z0-9_$]/.test(v.charAt(s - 1))) s--;
            while (e < v.length && /[A-Za-z0-9_$]/.test(v.charAt(e))) e++;
            var t = v.substring(s, e);
            return (t && t.length > 1) ? { t: t, s: s, e: e } : null;
        }

        function chipAt(t) {
            var d = LANGS[lang] || LANGS.plain;
            var lw = String(t || '').toLowerCase();
            return !!(d.kwSet[lw] || d.primSet[lw] || d.ctrlSet[lw] || d.modSet[lw] || d.litSet[lw]);
        }

        // Ctrl + clique numa palavra reservada abre a documentacao.
        ta.addEventListener('mousedown', function (ev) {
            if (!ev.ctrlKey) return;
            var tk = tokenAtPoint(ev.clientX, ev.clientY);
            if (!tk || !chipAt(tk.t)) return;
            ev.preventDefault();
            // Fixa o token clicado: um mousemove durante a requisicao da doc
            // nao pode trocar o token e fazer o tooltip ser descartado.
            global.__hideHover();
            ctrlPinned = true;
            global.__curHoverToken = tk.t;
            markWord(tk.s, tk.e);
            try {
                if (global.javaBridge && global.javaBridge.onKeywordClick) {
                    global.javaBridge.onKeywordClick(tk.t, ev.clientX, ev.clientY);
                }
            } catch (e) { }
        });

        // ---- tooltip de documentacao
        var tip = document.createElement('div');
        tip.id = 'hoverTip';
        tip.style.cssText = 'display:none;position:fixed;z-index:99;max-width:760px;padding:14px 16px;border-radius:12px;'
            + 'background:#161d2b;border:1px solid rgba(90,120,170,.45);color:#d7deea;font:12.5px/1.5 Segoe UI,Arial;'
            + 'pointer-events:auto;box-shadow:0 12px 32px rgba(0,0,0,.5)';
        document.body.appendChild(tip);

        var wordMark = document.createElement('div');
        wordMark.style.cssText = 'display:none;position:fixed;z-index:90;background:rgba(250,204,21,.18);'
            + 'border-bottom:1px solid rgba(250,204,21,.6);border-radius:2px;pointer-events:none;';
        document.body.appendChild(wordMark);

        global.__curHoverToken = '';
        var ctrlPinned = false;
        global.__hideHover = function () {
            ctrlPinned = false;
            // Sem limpar lastHover, passar o mouse de novo na MESMA palavra
            // cairia em "tk.t === lastHover" e nao reabriria o tooltip.
            lastHover = '';
            global.__curHoverToken = '';
            if (typeof cancelTipHide === 'function') cancelTipHide();
            tip.style.display = 'none';
            wordMark.style.display = 'none';
        };
        global.__showHover = function (token, html, x, y) {
            if (!token || token !== global.__curHoverToken) return;
            if (!html) { global.__hideHover(); return; }
            tip.innerHTML = '<div class="tip-body" id="tipBody">' + String(html) + '</div>'
                + '<div class="tip-actions">'
                + '<span class="tip-hint">Ctrl+I: insight da sele\u00e7\u00e3o</span>'
                + '<button type="button" class="tip-btn" id="tipCopy">Copiar</button>'
                + '<button type="button" class="tip-btn" id="tipClose">Fechar</button>'
                + '</div>';
            var body = document.getElementById('tipBody');
            if (body) {
                // Documenta\u00e7\u00e3o longa: rolagem interna, sem estourar a janela.
                body.style.maxHeight = Math.max(220, Math.min(560, window.innerHeight - 170)) + 'px';
                // Links da documenta\u00e7\u00e3o s\u00e3o informativos: n\u00e3o navegar para fora do editor.
                body.onclick = function (ev) {
                    var el = ev.target;
                    while (el && el !== body) {
                        if (el.tagName && el.tagName.toLowerCase() === 'a') {
                            if (ev.preventDefault) ev.preventDefault();
                            return false;
                        }
                        el = el.parentNode;
                    }
                    return true;
                };
            }
            tip.style.width = '';
            tip.style.maxWidth = Math.max(320, Math.min(760, window.innerWidth - 20)) + 'px';
            // Largura m\u00ednima confort\u00e1vel para tabelas e exemplos de c\u00f3digo.
            tip.style.minWidth = Math.min(460, window.innerWidth - 20) + 'px';
            tip.style.display = 'block';
            if (tip.offsetWidth > window.innerWidth - 16) {
                tip.style.width = (window.innerWidth - 16) + 'px';
            }
            var w = tip.offsetWidth || 760, h = tip.offsetHeight || 240;
            var left = x + 14;
            if (left + w > window.innerWidth - 8) left = Math.max(8, x - w - 16);
            var top = y + 14;
            if (top + h > window.innerHeight - 8) top = Math.max(8, window.innerHeight - h - 10);
            tip.style.left = left + 'px';
            tip.style.top = top + 'px';
            var closeBtn = document.getElementById('tipClose');
            if (closeBtn) closeBtn.onclick = function () { global.__hideHover(); try { ta.focus(); } catch (e) { } };
            var copyBtn = document.getElementById('tipCopy');
            if (copyBtn) copyBtn.onclick = function () {
                var body = document.getElementById('tipBody');
                var txt = body ? (body.innerText || body.textContent || '') : '';
                try { if (global.javaBridge && global.javaBridge.copyText) global.javaBridge.copyText(txt); } catch (e) { }
                copyBtn.innerHTML = 'Copiado!';
                setTimeout(function () { copyBtn.innerHTML = 'Copiar'; }, 1200);
            };
        };

        function rectForIndex(idx) {
            try {
                var r = ta.getBoundingClientRect();
                var lh = 20, pl = 14, pt = 12, w = acCharW();
                var before = (ta.value || '').substring(0, idx);
                var lines = before.split('\n');
                var line = lines.length - 1;
                var col = visualWidth(lines[line], lines[line].length);
                return { x: r.left + pl + col * w - ta.scrollLeft, y: r.top + pt + line * lh - ta.scrollTop, w: w, h: lh };
            } catch (e) { return null; }
        }
        function markWord(s, e) {
            var a = rectForIndex(s);
            if (!a) { wordMark.style.display = 'none'; return; }
            var ww = (e - s) * a.w;
            if (ww <= 0) { wordMark.style.display = 'none'; return; }
            wordMark.style.left = a.x + 'px';
            wordMark.style.top = a.y + 'px';
            wordMark.style.width = ww + 'px';
            wordMark.style.height = a.h + 'px';
            wordMark.style.display = 'block';
        }

        var tipHideTimer = null;
        function scheduleTipHide() {
            if (tipHideTimer) clearTimeout(tipHideTimer);
            tipHideTimer = setTimeout(function () { global.__hideHover(); }, 450);
        }
        function cancelTipHide() { if (tipHideTimer) { clearTimeout(tipHideTimer); tipHideTimer = null; } }
        tip.addEventListener('mouseenter', cancelTipHide);
        tip.addEventListener('mouseleave', scheduleTipHide);
        document.addEventListener('keydown', function (e) {
            if (e.key === 'Escape' || e.keyCode === 27) global.__hideHover();
        });

        var hoverTimer = null, lastHover = '';
        ta.addEventListener('mousemove', function (ev) {
            if (ctrlPinned) return;
            if (hoverTimer) clearTimeout(hoverTimer);
            var cx = ev.clientX, cy = ev.clientY;
            hoverTimer = setTimeout(function () {
                var tk = tokenAtPoint(cx, cy);
                if (!tk) {
                    global.__curHoverToken = ''; lastHover = '';
                    global.__hideHover();
                    return;
                }
                if (tk.t === lastHover) return;
                // Limpar o estado/tooltip anterior ANTES de fixar o novo token:
                // __hideHover() zera __curHoverToken (e lastHover). Se a ordem for
                // invertida, __showHover() descarta a resposta (token !== __curHoverToken)
                // e o tooltip nunca aparece.
                global.__hideHover();
                lastHover = tk.t;
                global.__curHoverToken = tk.t;
                markWord(tk.s, tk.e);
                try {
                    if (global.javaBridge && global.javaBridge.onHover) global.javaBridge.onHover(tk.t, cx, cy);
                } catch (e) { }
            }, 160);
        });
        ta.addEventListener('scroll', function () {
            if (hoverTimer) clearTimeout(hoverTimer);
            global.__curHoverToken = ''; lastHover = '';
            global.__hideHover();
        });
        ta.addEventListener('mouseleave', function () {
            if (hoverTimer) clearTimeout(hoverTimer);
            global.__curHoverToken = ''; lastHover = '';
            scheduleTipHide();
        });

        // ---- autocomplete (sugestoes vindas da documentacao)
        var acBox = document.createElement('div');
        acBox.id = 'acBox';
        acBox.style.cssText = 'display:none;position:fixed;z-index:120;min-width:180px;max-width:360px;max-height:220px;'
            + 'overflow:auto;background:#1b2230;border:1px solid #3a4a66;border-radius:8px;color:#d7deea;'
            + 'font:12px/1.5 Consolas,monospace;box-shadow:0 8px 22px rgba(0,0,0,.4);padding:4px 0;';
        document.body.appendChild(acBox);
        var acItems = [], acIndex = -1;

        function acXY() {
            try {
                var r = ta.getBoundingClientRect();
                var lh = 20, pl = 14, pt = 12;
                var p = ta.selectionStart || 0;
                var before = (ta.value || '').substring(0, p);
                var lines = before.split('\n');
                var line = lines.length - 1;
                var col = visualWidth(lines[line], lines[line].length);
                var w = acCharW();
                var x = r.left + pl + col * w - ta.scrollLeft;
                var y = r.top + pt + (line + 1) * lh - ta.scrollTop;
                return { x: Math.max(r.left + 4, x), y: y };
            } catch (e) { return { x: 80, y: 80 }; }
        }
        function acHide() { acBox.style.display = 'none'; acBox.innerHTML = ''; acItems = []; acIndex = -1; }
        function acPrefixNow() {
            try {
                var p = ta.selectionStart || 0;
                if (p !== (ta.selectionEnd || 0)) return '';
                var v = ta.value || '', s = p;
                while (s > 0 && /[A-Za-z0-9_.$]/.test(v.charAt(s - 1))) s--;
                var pre = v.substring(s, p);
                return pre.length >= 2 ? pre : '';
            } catch (e) { return ''; }
        }
        function acHighlight() {
            for (var i = 0; i < acBox.children.length; i++) {
                acBox.children[i].style.background = (i === acIndex ? '#2a3550' : 'transparent');
            }
        }
        function acAccept(i) {
            if (i < 0 || i >= acItems.length) { acHide(); return; }
            var t = acItems[i];
            var p = ta.selectionStart || 0, e = ta.selectionEnd || 0, v = ta.value || '', s = p;
            while (s > 0 && /[A-Za-z0-9_.$]/.test(v.charAt(s - 1))) s--;
            ta.value = v.substring(0, s) + t + v.substring(e);
            ta.selectionStart = ta.selectionEnd = s + t.length;
            acHide();
            render();
        }
        global.__completeResult = function (prefix, items) {
            try {
                if (!items || !items.length) return;
                if (prefix !== acPrefixNow()) return;
                acItems = items; acIndex = 0; acBox.innerHTML = '';
                for (var i = 0; i < items.length; i++) {
                    (function (idx) {
                        var d = document.createElement('div');
                        d.textContent = items[idx];
                        d.style.cssText = 'padding:3px 10px;white-space:nowrap;overflow:hidden;text-overflow:ellipsis;cursor:pointer;';
                        d.addEventListener('mousedown', function (ev) { ev.preventDefault(); acAccept(idx); });
                        acBox.appendChild(d);
                    })(i);
                }
                acHighlight();
                var xy = acXY();
                acBox.style.left = xy.x + 'px';
                acBox.style.top = xy.y + 'px';
                acBox.style.display = 'block';
            } catch (e) { }
        };
        function acRequest() {
            var pre = acPrefixNow();
            if (!pre) { acHide(); return; }
            try { if (global.javaBridge && global.javaBridge.onComplete) global.javaBridge.onComplete(pre); } catch (e) { }
        }
        var acTimer = null;
        function acSchedule() {
            if (acTimer) clearTimeout(acTimer);
            acTimer = setTimeout(acRequest, 160);
        }

        ta.addEventListener('blur', function () { setTimeout(acHide, 150); });
        ta.addEventListener('input', function () { render(); acSchedule(); });
        ta.addEventListener('scroll', syncScroll);
        ta.addEventListener('keyup', notify);
        ta.addEventListener('click', notify);
        ta.addEventListener('mouseup', notify);
        ta.addEventListener('select', notify);
        ta.addEventListener('keydown', function (e) {
            if (acBox.style.display === 'block') {
                if (e.key === 'ArrowDown') { e.preventDefault(); acIndex = Math.min(acItems.length - 1, acIndex + 1); acHighlight(); return; }
                if (e.key === 'ArrowUp') { e.preventDefault(); acIndex = Math.max(0, acIndex - 1); acHighlight(); return; }
                if (e.key === 'Enter' || e.key === 'Tab') { e.preventDefault(); acAccept(acIndex); return; }
                if (e.key === 'Escape') { e.preventDefault(); acHide(); return; }
            }
            if (e.ctrlKey && (e.key === ' ' || e.code === 'Space')) { e.preventDefault(); acRequest(); return; }
            if (e.key === 'Tab') {
                e.preventDefault();
                var s = ta.selectionStart || 0, en = ta.selectionEnd || 0, v = ta.value || '';
                ta.value = v.substring(0, s) + '    ' + v.substring(en);
                ta.selectionStart = ta.selectionEnd = s + 4;
                render();
            }
        });

        try { render(); } catch (e) {
            ta.className = 'plain';
            nums(ta.value || '');
            code.textContent = ta.value || '';
        }
    }

    if (typeof document !== 'undefined') {
        initEditor();
    }

    if (typeof module !== 'undefined' && module.exports) {
        var api = {
            LANGS: LANGS,
            DEFAULT_THEME: DEFAULT_THEME,
            tokenizeLine: tokenizeLine,
            highlightIncremental: highlightIncremental,
            invalidateCache: invalidateCache,
            setDocKeywords: function (map) { docKws = map; }
        };
        // Em Node o "global" da IIFE e o module.exports original. Mantem o mesmo
        // objeto como exports para que javaBridge e a API __* funcionem nos testes.
        for (var ak in api) { if (api.hasOwnProperty(ak)) global[ak] = api[ak]; }
        module.exports = global;
    }
})(this);
