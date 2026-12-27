// Diagnosticos executados antes do OpenLayers; mantido em ES5 para o WebView JavaFX.
(function () {
    'use strict';

    var MAX_LOGS = 100;
    var logs = [];
    var totalErros = 0;
    var listaErros = document.getElementById('erros-js');

    function timestamp() {
        return new Date().toISOString();
    }

    function textoDeErro(valor) {
        if (valor && valor.stack) { return String(valor.stack); }
        if (valor && valor.message) { return String(valor.message); }
        return String(valor);
    }

    function registrar(tipo, mensagem) {
        var texto = timestamp() + ' [' + tipo + '] ' + textoDeErro(mensagem);
        logs.push(texto);
        if (logs.length > MAX_LOGS) { logs.shift(); }
        window.kataphygeErros = logs;
        if (tipo === 'error' || tipo === 'unhandledrejection') { totalErros++; }
        window.kataphygeTotalErros = totalErros;
        if (window.javaBridge && typeof window.javaBridge.relatarErrosJs === 'function') {
            window.javaBridge.relatarErrosJs(String(totalErros));
        }
        if (listaErros) {
            var item = document.createElement('li');
            item.textContent = texto;
            listaErros.appendChild(item);
            while (listaErros.children.length > MAX_LOGS) {
                listaErros.removeChild(listaErros.firstChild);
            }
            listaErros.scrollTop = listaErros.scrollHeight;
        }
    }

    window.kataphygeErros = logs;
    window.kataphygeTotalErros = totalErros;
    window.onerror = function (mensagem, arquivo, linha, coluna, erro) {
        registrar('error', (erro ? textoDeErro(erro) : String(mensagem))
            + ' (' + String(arquivo) + ':' + String(linha) + ':' + String(coluna) + ')');
        return false;
    };
    window.onunhandledrejection = function (evento) {
        registrar('unhandledrejection', evento && evento.reason !== undefined
            ? evento.reason : 'rejeição sem motivo');
    };

    if (window.console) {
        ['error', 'warn'].forEach(function (metodo) {
            var original = window.console[metodo];
            try {
                window.console[metodo] = function () {
                    var partes = [];
                    for (var i = 0; i < arguments.length; i++) {
                        partes.push(textoDeErro(arguments[i]));
                    }
                    registrar(metodo, partes.join(' '));
                    if (typeof original === 'function') {
                        return original.apply(window.console, arguments);
                    }
                };
            } catch (e) {
                registrar('warn', 'Não foi possível interceptar console.' + metodo + ': ' + textoDeErro(e));
            }
        });
    }

    function sondar(nome) {
        try {
            var canvas = document.createElement('canvas');
            var gl = canvas.getContext(nome);
            if (!gl) { return { ok: false, renderer: '' }; }
            var renderer = 'desconhecido';
            try {
                var ext = gl.getExtension('WEBGL_debug_renderer_info');
                renderer = ext ? gl.getParameter(ext.UNMASKED_RENDERER_WEBGL) : gl.getParameter(gl.RENDERER);
            } catch (e) { /* mantém 'desconhecido' */ }
            return { ok: true, renderer: String(renderer) };
        } catch (e) {
            return { ok: false, renderer: '' };
        }
    }

    var webgl2 = sondar('webgl2');
    var webgl1 = sondar('webgl');
    if (!webgl1.ok) { webgl1 = sondar('experimental-webgl'); }
    window.kataphygeWebGl = {
        webgl: webgl1.ok,
        webgl2: webgl2.ok,
        renderer: webgl2.ok ? webgl2.renderer : webgl1.renderer,
        userAgent: String(navigator.userAgent)
    };

    var diagnostico = document.getElementById('diagnostico');
    if (diagnostico) {
        diagnostico.textContent =
            'WebGL:  ' + (webgl1.ok ? 'SIM' : 'NÃO') + '\n' +
            'WebGL2: ' + (webgl2.ok ? 'SIM' : 'NÃO') + '\n' +
            'Renderer: ' + (window.kataphygeWebGl.renderer || '-') + '\n' +
            'UA: ' + window.kataphygeWebGl.userAgent;
    }

    var resultados = document.getElementById('resultados-canvas');
    var canvas = document.getElementById('canvas-teste');
    var pngDataUrl = 'data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAABgAAAAYCAYAAADgdz34AAAAWUlEQVR4nGNgGCTgPw5ME0OpYhlc4/9TGngxOZYQZTAei6hvOLGWUGQ4MZbQ3gJKDUezhPqux+eLUQtGgAU0T6bDIydTbAlNS1Sy6gRaVTh0qTIZiLRs4AEAOa6Wgkzt2RcAAAAASUVORK5CYII=';

    function reportarTeste(nome, sucesso, motivo) {
        if (!resultados) { return; }
        var item = document.createElement('li');
        item.className = sucesso ? 'ok' : 'erro';
        item.textContent = nome + ': ' + (sucesso ? 'OK' : 'FALHA — ' + motivo);
        resultados.appendChild(item);
    }

    function pixelsVisiveis(contexto, x, y) {
        try {
            return contexto.getImageData(x, y, 1, 1).data[3] > 0;
        } catch (e) {
            throw new Error('getImageData: ' + textoDeErro(e));
        }
    }

    try {
        var contexto = canvas && canvas.getContext('2d');
        if (!contexto) { throw new Error('contexto 2D indisponível'); }
        contexto.clearRect(0, 0, canvas.width, canvas.height);
        contexto.beginPath();
        contexto.arc(30, 20, 9, 0, Math.PI * 2);
        contexto.fillStyle = '#ffca28';
        contexto.fill();
        contexto.strokeStyle = '#000000';
        contexto.stroke();
        if (!pixelsVisiveis(contexto, 30, 20)) { throw new Error('nenhum pixel após arc/fill'); }
        reportarTeste('A. Path direto', true);
    } catch (erro) {
        reportarTeste('A. Path direto', false, textoDeErro(erro));
    }

    try {
        var contextoPrincipal = canvas && canvas.getContext('2d');
        if (!contextoPrincipal) { throw new Error('contexto 2D indisponível'); }
        var canvasOffscreen = document.createElement('canvas');
        canvasOffscreen.width = 24;
        canvasOffscreen.height = 24;
        var contextoOffscreen = canvasOffscreen.getContext('2d');
        if (!contextoOffscreen) { throw new Error('contexto 2D offscreen indisponível'); }
        contextoOffscreen.beginPath();
        contextoOffscreen.arc(12, 12, 9, 0, Math.PI * 2);
        contextoOffscreen.fillStyle = '#42a5f5';
        contextoOffscreen.fill();
        contextoPrincipal.drawImage(canvasOffscreen, 78, 8);
        if (!pixelsVisiveis(contextoOffscreen, 12, 12)
                || !pixelsVisiveis(contextoPrincipal, 90, 20)) {
            throw new Error('pixels ausentes antes ou depois de drawImage');
        }
        reportarTeste('B. Canvas → Canvas', true);
    } catch (erro) {
        reportarTeste('B. Canvas → Canvas', false, textoDeErro(erro));
    }

    try {
        if (!canvas || !canvas.getContext('2d')) { throw new Error('contexto 2D indisponível'); }
        var imagem = new Image();
        imagem.onload = function () {
            try {
                var ctx = canvas.getContext('2d');
                ctx.drawImage(imagem, 144, 8, 24, 24);
                if (!pixelsVisiveis(ctx, 156, 20)) { throw new Error('PNG desenhado sem pixels opacos'); }
                reportarTeste('C. PNG DataURL (CSP img-src data:)', true);
            } catch (erroImagem) {
                reportarTeste('C. PNG DataURL (CSP img-src data:)', false, textoDeErro(erroImagem));
            }
        };
        imagem.onerror = function () {
            reportarTeste('C. PNG DataURL (CSP img-src data:)', false,
                'Image.onerror (CSP ou PNG inválido)');
        };
        imagem.src = pngDataUrl;
    } catch (erro) {
        reportarTeste('C. PNG DataURL (CSP img-src data:)', false, textoDeErro(erro));
    }
})();
