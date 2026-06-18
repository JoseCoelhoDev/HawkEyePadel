# Padel Impact Detector — Android App

Protótipo Android para deteção de impacto de bola em campo de padel.
Grava vídeo contínuo em buffer circular e analisa o lance quando pedido.

---

## Estrutura do projeto

```
app/src/main/java/com/padel/impactdetector/
├── MainActivity.kt               ← Navegação (Setup → Game → Result)
├── camera/
│   └── CameraHelper.kt           ← CameraX: preview + rolling buffer 5s chunks
├── ml/
│   ├── BallDetector.kt           ← TFLite YOLO + OpenCV blob fallback
│   └── ImpactAnalyzer.kt         ← Pipeline: tracking → detecção de impacto → veredito
├── ui/
│   ├── screens/
│   │   ├── SetupScreen.kt        ← Preview câmara + guias arrastáveis
│   │   ├── GameScreen.kt         ← Gravação + botão Veredito
│   │   └── ResultScreen.kt       ← Frame do impacto + DENTRO/FORA
│   └── theme/
│       └── Theme.kt              ← Paleta de cores
└── utils/
    └── ZonePreferences.kt        ← Persistência das zonas (DataStore)
```

---

## Setup antes de compilar

### 1. Converter o modelo YOLO para TFLite (no PC)

```bash
pip install ultralytics
python -c "
from ultralytics import YOLO
model = YOLO('yolov8n.pt')
model.export(format='tflite', imgsz=640, half=True)
# Gera: yolov8n_float16.tflite
"
```

Copiar o ficheiro gerado para:
```
app/src/main/assets/yolov8n_float16.tflite
```

> Criar a pasta `assets` se não existir:
> `app/src/main/assets/`

### 2. Dependências de sistema

- Android Studio Hedgehog ou superior
- JDK 17
- Android SDK 35

### 3. Compilar e instalar

```bash
./gradlew installDebug
```

Ou abrir no Android Studio e carregar Run ▶

---

## Como usar a app

1. **Setup** — Aponta o telemóvel para o campo. Arrasta os handles verdes
   (CHÃO) e laranja (VIDRO) para alinhar com as zonas reais. Carrega **INICIAR JOGO**.

2. **Jogo** — A câmara grava continuamente em buffer de 15 segundos.
   Quando há um lance duvidoso, carrega **⚡ VEREDITO**.

3. **Resultado** — A app analisa os últimos 15 segundos:
   - Faz tracking da bola com YOLO (fallback: frame differencing)
   - Deteta o primeiro impacto (inversão de direção vertical)
   - Verifica se o ponto de impacto está na zona CHÃO ou VIDRO
   - Mostra o frame do impacto + **DENTRO** ou **FORA**

---

## Notas técnicas

### Buffer de vídeo
- Chunks de 5 segundos, máximo 3 chunks = 15 segundos
- Gravados em `filesDir/padel_chunks/chunks/`
- Chunks mais antigos são apagados automaticamente

### Análise
- `MediaMetadataRetriever` para extrair frames dos chunks
- Máximo 600 frames por chunk (ajustável em `ImpactAnalyzer.kt`)
- GPU delegate ativado automaticamente se o dispositivo suportar

### Slow motion
- CameraX configura 720p com `QualitySelector`
- Para forçar 120fps: é necessário `Camera2Interop` com
  `CONTROL_AE_TARGET_FPS_RANGE = Range(120, 120)`
- A implementação atual grava na frame rate máxima disponível para 720p;
  adicionar o interop depois de confirmar que o dispositivo suporta

### Zonas
- Coordenadas normalizadas (0..1) guardadas em DataStore
- Persistem entre sessões — não precisas de reconfigurar
- Valores default aproximados para câmara de lado num campo standard

---

## Próximos passos sugeridos

- [ ] Forçar 120fps via Camera2Interop
- [ ] Mostrar clip de vídeo do impacto (ExoPlayer) em vez de frame estático
- [ ] Calibração automática das zonas (deteção de linhas do campo com OpenCV)
- [ ] Histórico de lances na sessão
- [ ] Exportar clip do impacto para galeria
