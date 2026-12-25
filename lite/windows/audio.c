#define MA_ENABLE_ONLY_SPECIFIC_BACKENDS
#define MA_ENABLE_DSOUND
#define MA_ENABLE_WINMM
#define MA_NO_ENCODING
#define MA_NO_GENERATION
#define MINIAUDIO_IMPLEMENTATION
#include "miniaudio.h"
#include "audio.h"

static ma_engine engine;
static ma_sound sound;
static ma_loshelf_node eqLow;
static ma_peak_node eqMid[8];
static ma_hishelf_node eqHigh;
static ma_uint32 rate, channels;
static int ready, loaded, eqReady;
// Aligned with NEKOPLAY Fx.FREQS (10-band EQ).
static const double eqFreqs[10] = {31.0, 62.0, 125.0, 250.0, 500.0, 1000.0, 2000.0, 4000.0, 8000.0, 16000.0};

int audioInit(void) {
    ma_engine_config cfg = ma_engine_config_init();
    cfg.channels = 2;
    cfg.sampleRate = 44100;
    ready = ma_engine_init(&cfg, &engine) == MA_SUCCESS;
    if (!ready) return 0;
    ma_node_graph *g = ma_engine_get_node_graph(&engine);
    ma_loshelf_node_config lc = ma_loshelf_node_config_init(2, 44100, 0.0, 0.707, eqFreqs[0]);
    ma_hishelf_node_config hc = ma_hishelf_node_config_init(2, 44100, 0.0, 0.707, eqFreqs[9]);
    int ok = ma_loshelf_node_init(g, &lc, NULL, &eqLow) == MA_SUCCESS;
    int midInit = 0;
    for (int i = 0; ok && i < 8; i++) {
        ma_peak_node_config pc = ma_peak_node_config_init(2, 44100, 0.0, 1.4, eqFreqs[i + 1]);
        ok = ma_peak_node_init(g, &pc, NULL, &eqMid[i]) == MA_SUCCESS;
        if (ok) midInit++;
    }
    if (ok) ok = ma_hishelf_node_init(g, &hc, NULL, &eqHigh) == MA_SUCCESS;
    if (ok) {
        ma_node_attach_output_bus(&eqLow, 0, &eqMid[0], 0);
        for (int i = 0; i < 7; i++)
            ma_node_attach_output_bus(&eqMid[i], 0, &eqMid[i + 1], 0);
        ma_node_attach_output_bus(&eqMid[7], 0, &eqHigh, 0);
        ma_node_attach_output_bus(&eqHigh, 0, ma_engine_get_endpoint(&engine), 0);
        eqReady = 1;
    } else {
        for (int i = 0; i < midInit; i++)
            ma_peak_node_uninit(&eqMid[i], NULL);
    }
    return ready;
}

void audioSetEq(int enabled, const int gainsDb[10]) {
    if (!eqReady) return;
    double g[10] = {0};
    if (enabled && gainsDb) {
        for (int i = 0; i < 10; i++) {
            int v = gainsDb[i];
            if (v < -12) v = -12;
            if (v > 12) v = 12;
            g[i] = (double)v;
        }
    }
    ma_loshelf_config lc = ma_loshelf2_config_init(ma_format_f32, 2, 44100, g[0], 0.707, eqFreqs[0]);
    ma_loshelf_node_reinit(&lc, &eqLow);
    for (int i = 0; i < 8; i++) {
        ma_peak_config pc = ma_peak2_config_init(ma_format_f32, 2, 44100, g[i + 1], 1.4, eqFreqs[i + 1]);
        ma_peak_node_reinit(&pc, &eqMid[i]);
    }
    ma_hishelf_config hc = ma_hishelf2_config_init(ma_format_f32, 2, 44100, g[9], 0.707, eqFreqs[9]);
    ma_hishelf_node_reinit(&hc, &eqHigh);
}

int audioLoad(const wchar_t *path) {
    if (!ready) return 0;
    if (loaded) ma_sound_uninit(&sound);
    loaded = ma_sound_init_from_file_w(&engine, path, MA_SOUND_FLAG_STREAM | MA_SOUND_FLAG_NO_SPATIALIZATION, NULL,
                                       NULL, &sound) == MA_SUCCESS;
    if (loaded) {
        if (eqReady) ma_node_attach_output_bus(&sound, 0, &eqLow, 0);
        ma_sound_get_data_format(&sound, NULL, &channels, &rate, NULL, 0);
    }
    return loaded;
}
void audioPlay(int active) {
    if (!loaded) return;
    if (active)
        ma_sound_start(&sound);
    else
        ma_sound_stop(&sound);
}
int audioEnded(void) {
    return loaded && ma_sound_at_end(&sound);
}
float audioPosition(void) {
    float seconds = 0;
    if (loaded) ma_sound_get_cursor_in_seconds(&sound, &seconds);
    return seconds;
}
float audioDuration(void) {
    float seconds = 0;
    if (loaded) ma_sound_get_length_in_seconds(&sound, &seconds);
    return seconds;
}
void audioSeek(float seconds) {
    if (loaded && seconds >= 0) ma_sound_seek_to_pcm_frame(&sound, (ma_uint64)(seconds * rate));
}
void audioVolume(float v) {
    if (ready) ma_engine_set_volume(&engine, v);
}
int audioSampleRate(void) {
    return loaded ? (int)rate : 0;
}
int audioChannels(void) {
    return loaded ? (int)channels : 0;
}
void audioClose(void) {
    if (loaded) ma_sound_uninit(&sound);
    if (eqReady) {
        ma_loshelf_node_uninit(&eqLow, NULL);
        for (int i = 0; i < 8; i++)
            ma_peak_node_uninit(&eqMid[i], NULL);
        ma_hishelf_node_uninit(&eqHigh, NULL);
        eqReady = 0;
    }
    if (ready) ma_engine_uninit(&engine);
}
