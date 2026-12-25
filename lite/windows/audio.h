#pragma once
#include <wchar.h>
int audioInit(void);
int audioLoad(const wchar_t *path);
void audioPlay(int active);
int audioEnded(void);
float audioPosition(void);
float audioDuration(void);
void audioSeek(float seconds);
void audioVolume(float v);
void audioSetEq(int enabled, const int gainsDb[10]);
int audioSampleRate(void);
int audioChannels(void);
void audioClose(void);
