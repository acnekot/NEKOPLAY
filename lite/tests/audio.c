#define MA_NO_DEVICE_IO
#define MA_NO_ENGINE
#define MA_NO_GENERATION
#define MA_NO_ENCODING
#define MINIAUDIO_IMPLEMENTATION
#include "miniaudio.h"
#include <assert.h>
// Exercise the same bundled decoders without opening the host audio device.
int main(int argc, char **argv) {
    assert(argc > 1);
    for (int i = 1; i < argc; i++) {
        ma_decoder d;
        ma_decoder_config config = ma_decoder_config_init(ma_format_f32, 2, 44100);
        assert(ma_decoder_init_file(argv[i], &config, &d) == MA_SUCCESS);
        ma_uint64 total = 0, n = 0;
        assert(ma_decoder_get_length_in_pcm_frames(&d, &total) == MA_SUCCESS);
        assert(total >= 44100 && total <= 48000);
        float buf[256 * 2];
        assert(ma_decoder_read_pcm_frames(&d, buf, 256, &n) == MA_SUCCESS && n == 256);
        assert(ma_decoder_seek_to_pcm_frame(&d, 22050) == MA_SUCCESS);
        assert(ma_decoder_read_pcm_frames(&d, buf, 256, &n) == MA_SUCCESS && n == 256);
        ma_decoder_uninit(&d);
        printf("Decoded and sought in %s\n", argv[i]);
    }
    return 0;
}
