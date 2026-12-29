// OpenLayers 10.11.0 em Canvas 2D; todo o tráfego do mapa permanece na origem local.
(function () {
    'use strict';

    var estadoEl = document.getElementById('estado');
    var mapa = null;
    var fonteMarcadores = null;
    var fonteRaios = null;
    var fonteFluxos = null;
    var fonteRiscos = null;
    var fonteRaiosMalha = null;
    var fonteSimulacoes = null;
    var fonteTiles = null;
    var camadaMarcadores = null;
    var camadas = {};
    var camadaRaiosMalha = null;
    var overlaysUsuario = [];
    var metodoSelecionado = 'tactical';
    var ultimoCursor = 0;
    var visibilidadeDesejada = {
        grade: true, vetor: true, tiles: false, raios: true, marcadores: true,
        fluxos: true, riscos: true, simulacoes: true
    };
    var marcadores = Object.create(null);
    var proximoIdMarcador = 1;
    var marcadorSelecionado = null;
    var tooltipOverlay = null;
    var tooltipCampos = {};
    var tooltipLinhas = {};
    var estilosCache = Object.create(null);
    var tileCarregadoRelatado = false;
    var erroTileRelatado = false;

    function dizer(texto, erro) {
        estadoEl.textContent = texto;
        estadoEl.className = erro ? 'erro' : 'ok';
        if (window.javaBridge && typeof window.javaBridge.relatarEstado === 'function') {
            window.javaBridge.relatarEstado(String(texto));
        }
    }

    function numeroValido(valor) {
        return typeof valor === 'number' && isFinite(valor);
    }

    function coordenada(longitude, latitude) {
        return ol.proj.fromLonLat([longitude, latitude]);
    }

    function corValida(cor) {
        return typeof cor === 'string' && /^#[0-9a-fA-F]{6}$/.test(cor);
    }

    function simboloValido(simbolo) {
        return typeof simbolo === 'string' && /^[a-z-]{2,30}$/.test(simbolo);
    }

    function chaveEstilo(marcador, selecionado) {
        return [
            marcador.metodo, marcador.simbolo, marcador.nivelId, marcador.cor,
            marcador.corContorno, Boolean(selecionado)
        ].join(':');
    }

    function poligonoRegular(contexto, lados, raio, rotacao) {
        contexto.beginPath();
        for (var i = 0; i < lados; i++) {
            var angulo = rotacao + i * Math.PI * 2 / lados;
            var x = Math.cos(angulo) * raio;
            var y = Math.sin(angulo) * raio;
            if (i === 0) { contexto.moveTo(x, y); }
            else { contexto.lineTo(x, y); }
        }
        contexto.closePath();
    }

    function desenharSimbolo(contexto, simbolo, raio) {
        switch (simbolo) {
        case 'triangulo':
            poligonoRegular(contexto, 3, raio, -Math.PI / 2);
            break;
        case 'losango':
            poligonoRegular(contexto, 4, raio, 0);
            break;
        case 'octogono':
            poligonoRegular(contexto, 8, raio, Math.PI / 8);
            break;
        case 'chama':
            contexto.beginPath();
            contexto.moveTo(0, raio);
            contexto.bezierCurveTo(-raio * 1.1, raio * 0.15, -raio * 0.55, -raio * 0.1, -raio * 0.2, -raio);
            contexto.bezierCurveTo(raio * 0.05, -raio * 0.3, raio * 0.55, -raio * 0.55, raio * 0.35, -raio);
            contexto.bezierCurveTo(raio * 1.25, -raio * 0.1, raio * 0.85, raio * 0.75, 0, raio);
            contexto.closePath();
            break;
        case 'hexagono':
            poligonoRegular(contexto, 6, raio, -Math.PI / 2);
            break;
        case 'quadrado-x':
            contexto.beginPath();
            contexto.rect(-raio * 0.78, -raio * 0.78, raio * 1.56, raio * 1.56);
            break;
        case 'alvo':
            contexto.beginPath();
            contexto.arc(0, 0, raio, 0, Math.PI * 2);
            break;
        case 'quadrado':
            contexto.beginPath();
            contexto.rect(-raio * 0.75, -raio * 0.75, raio * 1.5, raio * 1.5);
            break;
        case 'triangulo-invertido':
            poligonoRegular(contexto, 3, raio, Math.PI / 2);
            break;
        case 'pentagono':
            poligonoRegular(contexto, 5, raio, -Math.PI / 2);
            break;
        case 'trifolio':
            contexto.beginPath();
            contexto.arc(0, -raio * 0.38, raio * 0.48, 0, Math.PI * 2);
            contexto.moveTo(raio * 0.9, raio * 0.5);
            contexto.arc(raio * 0.34, raio * 0.2, raio * 0.48, 0, Math.PI * 2);
            contexto.moveTo(-raio * 0.42, raio * 0.98);
            contexto.arc(-raio * 0.34, raio * 0.2, raio * 0.48, 0, Math.PI * 2);
            break;
        default:
            poligonoRegular(contexto, 4, raio, Math.PI / 4);
        }
        contexto.fill();
        contexto.stroke();
        if (simbolo === 'quadrado-x') {
            contexto.beginPath();
            contexto.moveTo(-raio * 0.45, -raio * 0.45);
            contexto.lineTo(raio * 0.45, raio * 0.45);
            contexto.moveTo(raio * 0.45, -raio * 0.45);
            contexto.lineTo(-raio * 0.45, raio * 0.45);
            contexto.stroke();
        } else if (simbolo === 'octogono') {
            contexto.beginPath();
            contexto.moveTo(-raio * 0.42, 0);
            contexto.lineTo(raio * 0.42, 0);
            contexto.moveTo(0, -raio * 0.42);
            contexto.lineTo(0, raio * 0.42);
            contexto.stroke();
        } else if (simbolo === 'alvo') {
            contexto.beginPath();
            contexto.arc(0, 0, raio * 0.45, 0, Math.PI * 2);
            contexto.moveTo(-raio * 0.9, 0);
            contexto.lineTo(raio * 0.9, 0);
            contexto.moveTo(0, -raio * 0.9);
            contexto.lineTo(0, raio * 0.9);
            contexto.stroke();
        } else if (simbolo === 'trifolio') {
            contexto.beginPath();
            contexto.arc(0, 0, raio * 0.16, 0, Math.PI * 2);
            contexto.fillStyle = contexto.strokeStyle;
            contexto.fill();
        }
    }

    function svgIcone(cor, contorno) {
        var svg = '<svg xmlns="http://www.w3.org/2000/svg" width="32" height="32" viewBox="0 0 32 32">'
            + '<path d="M16 2 28 8v8c0 7-5 12-12 14C9 28 4 23 4 16V8z"'
            + ' fill="' + cor + '" stroke="' + contorno + '" stroke-width="2"/>'
            + '<circle cx="16" cy="15" r="3" fill="' + contorno + '"/></svg>';
        return 'data:image/svg+xml;charset=utf-8,' + encodeURIComponent(svg);
    }

    function criarEstiloMarcador(marcador, selecionado) {
        var chave = chaveEstilo(marcador, selecionado);
        if (estilosCache[chave]) { return estilosCache[chave]; }
        var tamanho = selecionado ? 11 : 9;
        var imagem;
        var renderer;
        if (marcador.metodo === 'icon') {
            imagem = new ol.style.Icon({
                src: svgIcone(marcador.cor, marcador.corContorno),
                anchor: [0.5, 0.5],
                scale: selecionado ? 1.1 : 0.9
            });
        } else if (marcador.metodo === 'circle') {
            imagem = new ol.style.Circle({
                radius: tamanho,
                fill: new ol.style.Fill({ color: marcador.cor }),
                stroke: new ol.style.Stroke({ color: marcador.corContorno, width: 2 })
            });
        } else if (marcador.metodo === 'overlay') {
            imagem = new ol.style.Circle({
                radius: tamanho,
                fill: new ol.style.Fill({ color: 'rgba(0, 0, 0, 0.01)' }),
                stroke: new ol.style.Stroke({ color: 'rgba(0, 0, 0, 0.01)', width: 1 })
            });
        } else {
            renderer = function (pixels, state) {
                var contexto = state.context;
                contexto.save();
                contexto.translate(pixels[0], pixels[1]);
                contexto.fillStyle = marcador.cor;
                contexto.strokeStyle = marcador.corContorno;
                contexto.lineWidth = selecionado ? 3 : 2;
                desenharSimbolo(contexto, marcador.simbolo, tamanho);
                contexto.restore();
            };
        }
        estilosCache[chave] = new ol.style.Style({ image: imagem, renderer: renderer });
        return estilosCache[chave];
    }

    function criarEstiloRaio(marcador) {
        var chave = 'raio:' + marcador.nivelId + ':' + marcador.corPreenchimento
            + ':' + marcador.corContorno + ':' + marcador.cor;
        if (!estilosCache[chave]) {
            estilosCache[chave] = new ol.style.Style({
                fill: new ol.style.Fill({ color: marcador.corPreenchimento }),
                stroke: new ol.style.Stroke({
                    color: marcador.cor,
                    width: 1.5,
                    lineDash: [6, 4]
                })
            });
        }
        return estilosCache[chave];
    }

    function criarAreaImpacto(marcador) {
        return ol.geom.Polygon.circular(
            [marcador.longitude, marcador.latitude], marcador.raio, 64
        ).transform('EPSG:4326', 'EPSG:3857');
    }

    function destinoGeodesico(longitude, latitude, leste, norte) {
        var raioTerra = 6371008.8;
        var distancia = Math.sqrt(leste * leste + norte * norte);
        var rumo = Math.atan2(leste, norte);
        var delta = distancia / raioTerra;
        var lat1 = latitude * Math.PI / 180;
        var lon1 = longitude * Math.PI / 180;
        var lat2 = Math.asin(Math.sin(lat1) * Math.cos(delta)
            + Math.cos(lat1) * Math.sin(delta) * Math.cos(rumo));
        var lon2 = lon1 + Math.atan2(
            Math.sin(rumo) * Math.sin(delta) * Math.cos(lat1),
            Math.cos(delta) - Math.sin(lat1) * Math.sin(lat2));
        return [((lon2 * 180 / Math.PI + 540) % 360) - 180, lat2 * 180 / Math.PI];
    }

    function criarCelulaFluxo(fluxo) {
        var metade = fluxo.tamanhoCelula / 2;
        var cantos = [
            destinoGeodesico(fluxo.longitude, fluxo.latitude, -metade, -metade),
            destinoGeodesico(fluxo.longitude, fluxo.latitude, metade, -metade),
            destinoGeodesico(fluxo.longitude, fluxo.latitude, metade, metade),
            destinoGeodesico(fluxo.longitude, fluxo.latitude, -metade, metade),
            destinoGeodesico(fluxo.longitude, fluxo.latitude, -metade, -metade)
        ].map(function (ponto) {
            return coordenada(ponto[0], ponto[1]);
        });
        return new ol.geom.Polygon([cantos]);
    }

    function estiloFluxo(feature) {
        var contagem = feature.get('fluxo').contagem;
        var opacidade = Math.min(0.82, 0.20 + Math.log1p(contagem) / 9);
        return new ol.style.Style({
            fill: new ol.style.Fill({ color: 'rgba(38, 166, 194, ' + opacidade.toFixed(3) + ')' }),
            stroke: new ol.style.Stroke({ color: 'rgba(153, 235, 245, 0.9)', width: 1 })
        });
    }

    function estiloSimulacao() {
        return new ol.style.Style({
            fill: new ol.style.Fill({ color: 'rgba(160, 110, 255, 0.20)' }),
            stroke: new ol.style.Stroke({ color: '#b99aff', width: 2, lineDash: [7, 4] })
        });
    }

    function formatarRaio(raio) {
        return raio >= 1000 ? (raio / 1000).toFixed(2) + ' km' : Math.round(raio) + ' m';
    }

    function criarTooltip() {
        var elemento = document.createElement('div');
        elemento.className = 'tooltip-tatico';
        elemento.hidden = true;
        [
            ['local', 'Local'],
            ['coordenada', 'Coordenada'],
            ['risco', 'Tipo de risco'],
            ['previsibilidade', 'Previsibilidade'],
            ['raio', 'Raio de abrangência'],
            ['contagem', 'Contagem agregada'],
            ['celula', 'Dimensão da célula (m)'],
            ['janela', 'Janela temporal UTC'],
            ['cenario', 'Cenário'],
            ['resultado', 'Resultado']
        ].forEach(function (linha) {
            var row = document.createElement('div');
            row.className = 'tooltip-linha';
            row.hidden = true;
            var titulo = document.createElement('span');
            titulo.className = 'tooltip-titulo';
            titulo.textContent = linha[1];
            var valor = document.createElement('span');
            valor.className = 'tooltip-valor';
            row.appendChild(titulo);
            row.appendChild(valor);
            elemento.appendChild(row);
            tooltipCampos[linha[0]] = valor;
            tooltipLinhas[linha[0]] = row;
        });
        tooltipOverlay = new ol.Overlay({
            element: elemento,
            positioning: 'bottom-center',
            offset: [0, -14],
            stopEvent: false
        });
        mapa.addOverlay(tooltipOverlay);
    }

    function mostrarTooltip(marcador) {
        if (!marcador || !tooltipOverlay) { return; }
        definirTooltip({
            local: marcador.local,
            coordenada: marcador.latitude.toFixed(6) + ', ' + marcador.longitude.toFixed(6),
            risco: marcador.tipoRotulo,
            previsibilidade: marcador.nivelRotulo,
            raio: formatarRaio(marcador.raio)
        }, marcador.longitude, marcador.latitude);
    }

    function definirTooltip(campos, longitude, latitude) {
        Object.keys(tooltipLinhas).forEach(function (chave) {
            var visivel = Object.prototype.hasOwnProperty.call(campos, chave);
            tooltipLinhas[chave].hidden = !visivel;
            if (visivel) { tooltipCampos[chave].textContent = String(campos[chave]); }
        });
        tooltipOverlay.getElement().hidden = false;
        tooltipOverlay.setPosition(coordenada(longitude, latitude));
    }

    function mostrarTooltipFluxo(feature) {
        var fluxo = feature.get('fluxo');
        definirTooltip({
            contagem: String(fluxo.contagem),
            celula: Math.round(fluxo.tamanhoCelula).toLocaleString('pt-BR'),
            janela: fluxo.inicioJanela + ' — ' + fluxo.fimJanela
        }, fluxo.longitude, fluxo.latitude);
    }

    function mostrarTooltipRisco(feature) {
        var risco = feature.get('risco');
        definirTooltip({
            risco: risco.tipoRotulo,
            previsibilidade: risco.nivelRotulo,
            raio: formatarRaio(risco.raio)
        }, risco.longitude, risco.latitude);
    }

    function mostrarTooltipSimulacao(feature) {
        var simulacao = feature.get('simulacao');
        definirTooltip({
            cenario: simulacao.cenario,
            resultado: simulacao.resultado,
            raio: formatarRaio(simulacao.raio)
        }, simulacao.longitude, simulacao.latitude);
    }

    function ocultarTooltip() {
        if (tooltipOverlay) { tooltipOverlay.getElement().hidden = true; }
    }

    function pixelDoMarcador(marcador) {
        return mapa.getPixelFromCoordinate(coordenada(marcador.longitude, marcador.latitude));
    }

    function encontrarMarcador(pixel) {
        if (!visibilidadeDesejada.marcadores) { return null; }
        var maisProximo = null;
        var menorDistancia = 18;
        Object.keys(marcadores).forEach(function (id) {
            var marcador = marcadores[id];
            var p = pixelDoMarcador(marcador);
            if (!p) { return; }
            var dx = p[0] - pixel[0];
            var dy = p[1] - pixel[1];
            var distancia = Math.sqrt(dx * dx + dy * dy);
            if (distancia <= menorDistancia) {
                menorDistancia = distancia;
                maisProximo = marcador;
            }
        });
        return maisProximo;
    }

    function encontrarFeatureMalha(pixel) {
        if (!mapa) { return null; }
        return mapa.forEachFeatureAtPixel(pixel, function (feature) {
            return feature.get('categoria') ? feature : undefined;
        });
    }

    function selecionarRisco(feature) {
        var risco = feature.get('risco');
        if (window.javaBridge && typeof window.javaBridge.riscoSelecionado === 'function') {
            window.javaBridge.riscoSelecionado(String(risco.id));
        }
    }

    function limparSelecao() {
        marcadorSelecionado = null;
        if (fonteMarcadores) {
            fonteMarcadores.getFeatures().forEach(function (feature) {
                feature.set('selecionado', false);
            });
        }
        overlaysUsuario.forEach(function (overlay) {
            overlay.getElement().classList.remove('selecionado');
        });
    }

    function selecionarMarcador(marcador) {
        limparSelecao();
        marcadorSelecionado = marcador.id;
        marcador.featureCentro.set('selecionado', true);
        if (marcador.overlay) {
            marcador.overlay.getElement().classList.add('selecionado');
        }
        ocultarTooltip();
        if (window.javaBridge && typeof window.javaBridge.marcadorSelecionado === 'function') {
            window.javaBridge.marcadorSelecionado(
                String(marcador.id), marcador.local, marcador.tipoId,
                marcador.nivelId, String(marcador.raio), String(marcador.latitude),
                String(marcador.longitude)
            );
        }
    }

    function criarOverlay(marcador) {
        var elemento = document.createElement('div');
        elemento.className = 'marcador-overlay nivel-' + marcador.nivelId.toLowerCase()
            + ' simbolo-' + marcador.simbolo;
        elemento.setAttribute('data-marker-id', String(marcador.id));
        elemento.setAttribute('title', marcador.local);
        elemento.addEventListener('click', function (evento) {
            evento.stopPropagation();
            selecionarMarcador(marcador);
        });
        var overlay = new ol.Overlay({
            element: elemento,
            positioning: 'center-center',
            stopEvent: false
        });
        mapa.addOverlay(overlay);
        overlay.setPosition(coordenada(marcador.longitude, marcador.latitude));
        marcador.overlay = overlay;
        return overlay;
    }

    function encontrarMarcadorExato(latitude, longitude) {
        if (!visibilidadeDesejada.marcadores) { return null; }
        var ids = Object.keys(marcadores);
        for (var i = 0; i < ids.length; i++) {
            var marcador = marcadores[ids[i]];
            if (Math.abs(marcador.latitude - latitude) <= 0.00001
                    && Math.abs(marcador.longitude - longitude) <= 0.00001) {
                return marcador;
            }
        }
        return null;
    }

    function iniciarMapa() {
        if (typeof ol === 'undefined') {
            dizer('ol.js ausente ou inválido.', true);
            return;
        }
        try {
            var diagnostico = document.getElementById('diagnostico');
            if (diagnostico) {
                diagnostico.textContent += '\nOpenLayers: ' + ol.VERSION + ' (Canvas 2D)';
            }

            fonteTiles = new ol.source.XYZ({
                url: location.origin + '/tiles/{z}/{x}/{y}.png',
                maxZoom: 19,
                wrapX: true,
                attributions: 'Tiles offline locais'
            });
            fonteTiles.on('tileloadend', function () {
                if (!tileCarregadoRelatado && !erroTileRelatado) {
                    tileCarregadoRelatado = true;
                    dizer('Tiles carregados • aumente o zoom para ver ruas e edificações.', false);
                }
            });
            fonteTiles.on('tileloaderror', function () {
                if (!erroTileRelatado) {
                    erroTileRelatado = true;
                    dizer('Falha ao carregar tiles pelo servidor local. Verifique Base Online (OSM) e a conexão.',
                        true);
                    if (window.console && window.console.error) {
                        window.console.error('Falha ao carregar tile XYZ pelo servidor local.');
                    }
                }
            });
            var camadaTiles = new ol.layer.Tile({ source: fonteTiles, visible: false });
            var fonteMundo = new ol.source.Vector({
                url: '/mundo.geojson',
                format: new ol.format.GeoJSON({ dataProjection: 'EPSG:4326' }),
                wrapX: true,
                attributions: 'Natural Earth 1:110m Admin 0 — domínio público'
            });
            fonteMundo.on('featuresloaderror', function () {
                dizer('Mapa-múndi ausente ou inválido: verifique resources/mapa/mundo.geojson.', true);
                if (window.console && window.console.error) {
                    window.console.error('Falha ao carregar /mundo.geojson (Natural Earth).');
                }
            });
            var camadaMundo = new ol.layer.Vector({
                source: fonteMundo,
                style: new ol.style.Style({
                    fill: new ol.style.Fill({ color: 'rgba(23, 39, 51, 0.16)' }),
                    stroke: new ol.style.Stroke({ color: '#304654', width: 0.7 })
                })
            });
            var fonteVetor = new ol.source.Vector({
                url: '/urbano.geojson',
                format: new ol.format.GeoJSON({ dataProjection: 'EPSG:4326' }),
                wrapX: true
            });
            var camadaVetor = new ol.layer.Vector({
                source: fonteVetor,
                style: new ol.style.Style({
                    fill: new ol.style.Fill({ color: 'rgba(89, 153, 167, 0.18)' }),
                    stroke: new ol.style.Stroke({ color: '#75aebb', width: 1.4 })
                })
            });
            var camadaGrade = new ol.layer.Graticule({
                wrapX: true,
                showLabels: true,
                targetSize: 110,
                strokeStyle: new ol.style.Stroke({
                    color: 'rgba(90, 153, 181, 0.42)',
                    width: 1,
                    lineDash: [3, 5]
                }),
                lonLabelPosition: 0.15,
                latLabelPosition: 0.9
            });
            fonteMarcadores = new ol.source.Vector();
            fonteRaios = new ol.source.Vector();
            fonteFluxos = new ol.source.Vector();
            fonteRiscos = new ol.source.Vector();
            fonteRaiosMalha = new ol.source.Vector();
            fonteSimulacoes = new ol.source.Vector();
            var camadaRaios = new ol.layer.Vector({
                source: fonteRaios,
                style: function (feature) {
                    return criarEstiloRaio(feature.get('marcador'));
                }
            });
            camadaRaiosMalha = new ol.layer.Vector({
                source: fonteRaiosMalha,
                style: function (feature) {
                    return criarEstiloRaio(feature.get('marcador'));
                }
            });
            camadaMarcadores = new ol.layer.Vector({
                source: fonteMarcadores,
                style: function (feature) {
                    return criarEstiloMarcador(feature.get('marcador'), feature.get('selecionado'));
                }
            });
            var camadaFluxos = new ol.layer.Vector({
                source: fonteFluxos,
                style: estiloFluxo
            });
            var camadaRiscos = new ol.layer.Vector({
                source: fonteRiscos,
                style: function (feature) {
                    return criarEstiloMarcador(feature.get('marcador'), false);
                }
            });
            var camadaSimulacoes = new ol.layer.Vector({
                source: fonteSimulacoes,
                style: estiloSimulacao
            });
            camadas = {
                tiles: camadaTiles,
                vetor: camadaVetor,
                grade: camadaGrade,
                raios: camadaRaios,
                marcadores: camadaMarcadores,
                fluxos: camadaFluxos,
                riscos: camadaRiscos,
                simulacoes: camadaSimulacoes
            };
            mapa = new ol.Map({
                target: 'mapa',
                layers: [
                    camadaTiles, camadaMundo, camadaVetor, camadaGrade, camadaFluxos,
                    camadaSimulacoes, camadaRaios, camadaRaiosMalha, camadaMarcadores, camadaRiscos
                ],
                view: new ol.View({
                    center: coordenada(0, 10),
                    zoom: 2.2,
                    minZoom: 1,
                    maxZoom: 19
                }),
                controls: ol.control.defaults.defaults().extend([
                    new ol.control.ScaleLine({ units: 'metric' })
                ])
            });
            Object.keys(camadas).forEach(function (id) {
                camadas[id].setVisible(visibilidadeDesejada[id]);
            });
            camadaRaiosMalha.setVisible(visibilidadeDesejada.riscos);
            criarTooltip();
            mapa.once('rendercomplete', function () {
                dizer('Mapa local pronto • OpenLayers 10.11.0 • Canvas 2D');
            });
            mapa.on('click', function (evento) {
                var marcador = encontrarMarcador(evento.pixel);
                var featureMalha = encontrarFeatureMalha(evento.pixel);
                if (marcador) {
                    selecionarMarcador(marcador);
                } else if (featureMalha && featureMalha.get('categoria') === 'risco') {
                    limparSelecao();
                    selecionarRisco(featureMalha);
                } else {
                    limparSelecao();
                    ocultarTooltip();
                }
                if (!featureMalha && window.javaBridge
                        && typeof window.javaBridge.mapaClicado === 'function') {
                    var ll = ol.proj.toLonLat(evento.coordinate);
                    var longitude = ((ll[0] + 180) % 360 + 360) % 360 - 180;
                    window.javaBridge.mapaClicado(String(ll[1]), String(longitude),
                        String(marcador ? marcador.raio : 350),
                        marcador ? String(marcador.id) : '');
                }
            });
            mapa.on('pointermove', function (evento) {
                var sobreMarcador = evento.dragging ? null : encontrarMarcador(evento.pixel);
                var featureMalha = evento.dragging ? null : encontrarFeatureMalha(evento.pixel);
                if (sobreMarcador) {
                    mostrarTooltip(sobreMarcador);
                } else if (featureMalha && featureMalha.get('categoria') === 'fluxo') {
                    mostrarTooltipFluxo(featureMalha);
                } else if (featureMalha && featureMalha.get('categoria') === 'risco') {
                    mostrarTooltipRisco(featureMalha);
                } else if (featureMalha && featureMalha.get('categoria') === 'simulacao') {
                    mostrarTooltipSimulacao(featureMalha);
                } else {
                    ocultarTooltip();
                }

                var agora = Date.now();
                if (evento.dragging || agora - ultimoCursor < 140) { return; }
                ultimoCursor = agora;
                if (window.javaBridge && typeof window.javaBridge.cursorAtualizado === 'function') {
                    var ll = ol.proj.toLonLat(evento.coordinate);
                    var longitude = ((ll[0] + 180) % 360 + 360) % 360 - 180;
                    window.javaBridge.cursorAtualizado(String(ll[1]), String(longitude),
                        String(mapa.getView().getZoom()));
                }
            });
            dizer('Inicializando mapa-múndi, grade global e camadas locais...');
        } catch (erro) {
            dizer('Falha ao iniciar o mapa: ' + erro, true);
            if (window.console && window.console.error) { window.console.error(erro); }
        }
    }

    window.kataphygeIrPara = function (latitude, longitude, zoom) {
        if (!mapa || !numeroValido(latitude) || !numeroValido(longitude) || !numeroValido(zoom)
                || latitude < -90 || latitude > 90 || longitude < -180 || longitude > 180
                || zoom < 1 || zoom > 19) {
            return false;
        }
        mapa.getView().animate({
            center: coordenada(longitude, latitude),
            zoom: zoom,
            duration: 450
        }, function (concluido) {
            if (!concluido) { return; }
            var marcador = encontrarMarcadorExato(latitude, longitude);
            if (marcador) { mostrarTooltip(marcador); }
            else { ocultarTooltip(); }
        });
        return true;
    };

    window.kataphygeAdicionarMarcador = function (
            latitude, longitude, local, tipoId, tipoRotulo, simbolo,
            nivelId, nivelRotulo, cor, corPreenchimento, corContorno, raio, metodo) {
        if (!mapa || !numeroValido(latitude) || !numeroValido(longitude)
                || latitude < -90 || latitude > 90 || longitude < -180 || longitude > 180
                || !numeroValido(raio) || raio < 50 || raio > 50_000
                || typeof tipoId !== 'string' || !/^[A-Z_]{2,40}$/.test(tipoId)
                || typeof tipoRotulo !== 'string' || tipoRotulo.length > 80
                || !simboloValido(simbolo) || typeof nivelId !== 'string'
                || !/^[A-Z_]{2,40}$/.test(nivelId)
                || typeof nivelRotulo !== 'string' || nivelRotulo.length > 80
                || !corValida(cor) || !corValida(corContorno)
                || typeof corPreenchimento !== 'string'
                || !/^rgba\(\s*\d{1,3}\s*,\s*\d{1,3}\s*,\s*\d{1,3}\s*,\s*0?\.\d+\s*\)$/.test(corPreenchimento)
                || ['tactical', 'circle', 'icon', 'overlay'].indexOf(metodo) < 0) {
            return -1;
        }
        var descricao = String(local || '').replace(/\s+/g, ' ').trim().substring(0, 80);
        if (!descricao) { descricao = 'Área consultada'; }
        var id = proximoIdMarcador++;
        var marcador = {
            id: id,
            latitude: latitude,
            longitude: longitude,
            local: descricao,
            tipoId: tipoId,
            tipoRotulo: tipoRotulo,
            simbolo: simbolo,
            nivelId: nivelId,
            nivelRotulo: nivelRotulo,
            cor: cor,
            corPreenchimento: corPreenchimento,
            corContorno: corContorno,
            raio: Math.round(raio),
            metodo: metodo
        };
        marcador.featureCentro = new ol.Feature({
            geometry: new ol.geom.Point(coordenada(longitude, latitude)),
            marcador: marcador,
            selecionado: false
        });
        marcador.featureRaio = new ol.Feature({
            geometry: criarAreaImpacto(marcador),
            marcador: marcador
        });
        marcadores[id] = marcador;
        fonteMarcadores.addFeature(marcador.featureCentro);
        fonteRaios.addFeature(marcador.featureRaio);
        if (metodo === 'overlay') {
            marcador.overlay = criarOverlay(marcador);
            overlaysUsuario.push(marcador.overlay);
            marcador.overlay.getElement().hidden = !visibilidadeDesejada.marcadores;
        }
        selecionarMarcador(marcador);
        return id;
    };

    window.kataphygeLimparMarcadores = function () {
        if (!fonteMarcadores || !fonteRaios || !mapa) { return 0; }
        fonteMarcadores.clear();
        fonteRaios.clear();
        overlaysUsuario.forEach(function (overlay) { mapa.removeOverlay(overlay); });
        overlaysUsuario = [];
        marcadorSelecionado = null;
        marcadores = Object.create(null);
        ocultarTooltip();
        return 0;
    };

    window.kataphygeContagemMarcadores = function () {
        return fonteMarcadores ? fonteMarcadores.getFeatures().length : 0;
    };

    window.kataphygeAtualizarRaio = function (id, raio) {
        if (!numeroValido(id) || !numeroValido(raio) || raio < 50 || raio > 50_000) { return false; }
        var marcador = marcadores[id];
        if (!marcador) { return false; }
        marcador.raio = Math.round(raio);
        marcador.featureRaio.setGeometry(criarAreaImpacto(marcador));
        return true;
    };

    window.kataphygeDefinirRaioPadrao = function (raio) {
        return numeroValido(raio) && raio >= 50 && raio <= 50_000;
    };

    window.kataphygeDefinirModoOnline = function (habilitado) {
        if (typeof habilitado !== 'boolean' || !fonteTiles) { return false; }
        fonteTiles.setAttributions(habilitado
            ? '© OpenStreetMap contributors'
            : 'Tiles offline locais');
        return true;
    };

    window.kataphygeSelecionarMetodo = function (metodo) {
        if (['tactical', 'circle', 'icon', 'overlay'].indexOf(metodo) < 0) { return false; }
        metodoSelecionado = metodo;
        return true;
    };

    window.kataphygeSetCamada = function (id, visivel) {
        if (!Object.prototype.hasOwnProperty.call(visibilidadeDesejada, id)
                || typeof visivel !== 'boolean') {
            return false;
        }
        visibilidadeDesejada[id] = visivel;
        if (camadas[id]) { camadas[id].setVisible(visivel); }
        if (id === 'riscos' && camadaRaiosMalha) {
            camadaRaiosMalha.setVisible(visivel);
        }
        if (id === 'marcadores') {
            overlaysUsuario.forEach(function (overlay) {
                overlay.getElement().hidden = !visivel;
            });
            if (!visivel) { ocultarTooltip(); }
        }
        return true;
    };

    window.kataphygeLimparFluxos = function () {
        if (!fonteFluxos) { return false; }
        fonteFluxos.clear();
        return true;
    };

    window.kataphygeAdicionarFluxo = function (
            latitude, longitude, tamanhoCelula, inicioJanela, fimJanela, contagem) {
        if (!fonteFluxos || !numeroValido(latitude) || latitude < -90 || latitude > 90
                || !numeroValido(longitude) || longitude < -180 || longitude > 180
                || !numeroValido(tamanhoCelula) || tamanhoCelula < 100
                || !Number.isInteger(contagem) || contagem < 5
                || typeof inicioJanela !== 'string' || typeof fimJanela !== 'string'
                || !/^\d{4}-\d\d-\d\dT.*Z$/.test(inicioJanela)
                || !/^\d{4}-\d\d-\d\dT.*Z$/.test(fimJanela)) {
            return false;
        }
        var inicio = Date.parse(inicioJanela);
        var fim = Date.parse(fimJanela);
        if (!isFinite(inicio) || !isFinite(fim) || fim - inicio < 60_000) { return false; }
        var fluxo = {
            latitude: latitude,
            longitude: longitude,
            tamanhoCelula: tamanhoCelula,
            inicioJanela: inicioJanela,
            fimJanela: fimJanela,
            contagem: contagem
        };
        fonteFluxos.addFeature(new ol.Feature({
            geometry: criarCelulaFluxo(fluxo),
            categoria: 'fluxo',
            fluxo: fluxo
        }));
        return true;
    };

    window.kataphygeLimparRiscos = function () {
        if (!fonteRiscos || !fonteRaiosMalha) { return false; }
        fonteRiscos.clear();
        fonteRaiosMalha.clear();
        return true;
    };

    window.kataphygeAdicionarRisco = function (
            id, latitude, longitude, raio, tipoId, tipoRotulo, simbolo,
            nivelId, nivelRotulo, cor, corPreenchimento, corContorno) {
        if (!fonteRiscos || !fonteRaiosMalha || !Number.isSafeInteger(id) || id <= 0
                || !numeroValido(latitude) || latitude < -90 || latitude > 90
                || !numeroValido(longitude) || longitude < -180 || longitude > 180
                || !numeroValido(raio) || raio < 50
                || typeof tipoId !== 'string' || !/^[A-Z_]{2,40}$/.test(tipoId)
                || typeof tipoRotulo !== 'string' || tipoRotulo.length > 80
                || !simboloValido(simbolo)
                || typeof nivelId !== 'string' || !/^[A-Z_]{2,40}$/.test(nivelId)
                || typeof nivelRotulo !== 'string' || nivelRotulo.length > 80
                || !corValida(cor) || !corValida(corContorno)
                || typeof corPreenchimento !== 'string'
                || !/^rgba\(\s*\d{1,3}\s*,\s*\d{1,3}\s*,\s*\d{1,3}\s*,\s*0?\.\d+\s*\)$/.test(corPreenchimento)) {
            return false;
        }
        var risco = {
            id: id,
            latitude: latitude,
            longitude: longitude,
            raio: raio,
            tipoId: tipoId,
            tipoRotulo: tipoRotulo,
            simbolo: simbolo,
            nivelId: nivelId,
            nivelRotulo: nivelRotulo,
            cor: cor,
            corPreenchimento: corPreenchimento,
            corContorno: corContorno,
            metodo: 'tactical'
        };
        var marcador = {
            id: id,
            latitude: latitude,
            longitude: longitude,
            raio: raio,
            tipoId: tipoId,
            tipoRotulo: tipoRotulo,
            simbolo: simbolo,
            nivelId: nivelId,
            nivelRotulo: nivelRotulo,
            cor: cor,
            corPreenchimento: corPreenchimento,
            corContorno: corContorno,
            metodo: 'tactical'
        };
        fonteRiscos.addFeature(new ol.Feature({
            geometry: new ol.geom.Point(coordenada(longitude, latitude)),
            categoria: 'risco',
            risco: risco,
            marcador: marcador
        }));
        fonteRaiosMalha.addFeature(new ol.Feature({
            geometry: ol.geom.Polygon.circular([longitude, latitude], raio, 64)
                .transform('EPSG:4326', 'EPSG:3857'),
            categoria: 'risco',
            risco: risco,
            marcador: marcador
        }));
        return true;
    };

    window.kataphygeLimparSimulacoes = function () {
        if (!fonteSimulacoes) { return false; }
        fonteSimulacoes.clear();
        return true;
    };

    window.kataphygeAdicionarSimulacao = function (cenario, resultado, latitude, longitude, raio) {
        if (!fonteSimulacoes || typeof cenario !== 'string' || !/^[A-Z][A-Z0-9_]{0,63}$/.test(cenario)
                || typeof resultado !== 'string' || !/^[A-Z][A-Z0-9_]{0,63}$/.test(resultado)
                || !numeroValido(latitude) || latitude < -90 || latitude > 90
                || !numeroValido(longitude) || longitude < -180 || longitude > 180
                || !numeroValido(raio) || raio < 50) {
            return false;
        }
        var simulacao = {
            cenario: cenario,
            resultado: resultado,
            latitude: latitude,
            longitude: longitude,
            raio: raio
        };
        fonteSimulacoes.addFeature(new ol.Feature({
            geometry: ol.geom.Polygon.circular([longitude, latitude], raio, 64)
                .transform('EPSG:4326', 'EPSG:3857'),
            categoria: 'simulacao',
            simulacao: simulacao
        }));
        return true;
    };

    window.kataphygeAlternarDiagnostico = function (visivel) {
        document.getElementById('painel-diagnostico').hidden = visivel !== true;
        return true;
    };

    window.kataphygeConectarPonte = function () {
        var ponte = window.javaBridge;
        if (!ponte) { return false; }
        var diagnostico = window.kataphygeWebGl || {};
        ponte.relatarWebGl(
            String(diagnostico.webgl), String(diagnostico.webgl2), String(diagnostico.renderer || ''));
        ponte.relatarErrosJs(String(window.kataphygeTotalErros || 0));
        ponte.relatarEstado(estadoEl.textContent);
        return true;
    };

    iniciarMapa();
})();
