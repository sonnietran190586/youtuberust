/* Prints reference output of one JamesDSP effect for the `src/dsp` tests, linked against the whole
 * original library (ThePBone/JamesDSPManager 1b9f89d, GPLv2). Build and run: link every .c of the library.
 *
 * effects <name> <rate> <out.f32> [file]   writes the last 2048 of 16384 stereo frames
 * (to a file, because the library itself prints to stdout)
 */
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include "jdsp/jdsp_header.h"
extern void cos_fib_paraunitary1(unsigned int N, unsigned int m, unsigned int L, double df, double *h_opt);
extern double getOptimalDF(unsigned int N, unsigned int m);
#define BLOCK 1024
#define BLOCKS 16
int main(int argc, char **argv)
{
	static JamesDSPLib j;
	const char *name = argv[1];
	if (!strcmp(name, "widening_prototype"))
	{
		double h[20];
		cos_fib_paraunitary1(5, 2, 20, getOptimalDF(5, 2), h);
		for (int i = 0; i < 20; i++)
			printf("%.17g,\n", h[i]);
		return 0;
	}
	JamesDSPGlobalMemoryAllocation();
	JamesDSPInit(&j, BLOCK, (float)atoi(argv[2]));
	j.fs = (float)atoi(argv[2]);
	void (*process)(JamesDSPLib *, size_t) = 0;
	if (!strcmp(name, "tube")) { VacuumTubeEnable(&j); VacuumTubeSetGain(&j, 6.0); process = VacuumTubeProcess; }
	if (!strcmp(name, "bass")) { BassBoostSetParam(&j, 9.0f); BassBoostEnable(&j); process = BassBoostProcess; }
	if (!strcmp(name, "widening")) { StereoEnhancementRefresh(&j); StereoEnhancementSetParam(&j, 0.7f); StereoEnhancementEnable(&j); process = StereoEnhancementProcess; }
	if (!strncmp(name, "reverb", 6)) { Reverb_SetParam(&j, atoi(name + 6)); ReverbEnable(&j); process = ReverbProcess; }
	if (!strncmp(name, "bs2b", 4))
	{
		int m = atoi(name + 4);
		BS2BInit(&j.advXF.bs2b[m], (unsigned)j.fs, m ? BS2B_JMEIER_CLEVEL : BS2B_DEFAULT_CLEVEL);
		j.advXF.mode = m; process = CrossfeedProcess;
	}
	if (!strncmp(name, "compressor", 10))
	{
		double freq[7] = { 95, 200, 400, 800, 1600, 3400, 7500 }, gains[7] = { 0.5, -0.4, 0.8, 0, -0.7, 0.3, 1.0 };
		CompressorSetParam(&j, 0.22f, atoi(name + 10), 0, 1);
		CompressorSetGain(&j, freq, gains, 1);
		CompressorEnable(&j, 1); process = CompressorProcess;
	}
	if (!strcmp(name, "script"))
	{
		static char text[1 << 20];
		FILE *f = fopen(argv[4], "rb");
		text[fread(text, 1, sizeof(text) - 1, f)] = 0;
		if (LiveProgStringParser(&j, text) != 1) return 4;
		LiveProgEnable(&j); process = LiveProgProcess;
	}
	if (!strcmp(name, "ddc"))
	{
		static char text[1 << 20];
		FILE *f = fopen(argv[4], "rb");
		text[fread(text, 1, sizeof(text) - 1, f)] = 0;
		if (DDCStringParser(&j, text) < 1) return 3;
		DDCEnable(&j, 1); process = DDCProcess;
	}
	if (!strcmp(name, "graphic_eq"))
	{
		ArbitraryResponseEqualizerStringParser(&j, "GraphicEQ: 20 0; 100 6; 1000 -4.5; 8000 5; 20000 -12");
		ArbitraryResponseEqualizerEnable(&j, 1); process = ArbitraryResponseEqualizerProcess;
	}
	if (!strncmp(name, "hrtf", 4) || !strcmp(name, "matrix"))
	{
		/* The four impulse responses of a crossfeed mode, or of a convolver given 1, 2, 3 and 4 on
		 * its channels: left input to both outputs, then right input to both outputs. */
		FILE *f = fopen(argv[3], "wb");
		for (int side = 0; side < 2; side++)
		{
			if (name[0] == 'h') { j.crossfeedForceRefresh = 1; CrossfeedChangeMode(&j, atoi(name + 4)); CrossfeedEnable(&j, 1); process = CrossfeedProcess; }
			else { float h[8] = { 1, 2, 3, 4 }; Convolver1DLoadImpulseResponse(&j, h, 4, 2, 1); Convolver1DEnable(&j); process = j.conv.process; }
			for (int b = 0; b < BLOCKS; b++)
			{
				memset(j.tmpBuffer[0], 0, BLOCK * 4); memset(j.tmpBuffer[1], 0, BLOCK * 4);
				if (!b) j.tmpBuffer[side][0] = 1.0f;
				process(&j, BLOCK);
				fwrite(j.tmpBuffer[0], 4, BLOCK, f); fwrite(j.tmpBuffer[1], 4, BLOCK, f);
			}
		}
		fclose(f);
		return 0;
	}
	if (!process) return 2;
	FILE *out = fopen(argv[3], "wb");
	uint32_t s = 1;
	for (int b = 0; b < BLOCKS; b++)
	{
		for (int i = 0; i < BLOCK; i++)
		{
			s = s * 1664525u + 1013904223u; j.tmpBuffer[0][i] = (s >> 8) / 8388608.0f - 1.0f;
			s = s * 1664525u + 1013904223u; j.tmpBuffer[1][i] = (s >> 8) / 8388608.0f - 1.0f;
		}
		if (process == BassBoostProcess)
		{
			/* It applies a retuned filter to the whole block; go frame by frame to be independent of its size. */
			float *l = j.tmpBuffer[0], *r = j.tmpBuffer[1];
			for (int i = 0; i < BLOCK; i++) { j.tmpBuffer[0] = l + i; j.tmpBuffer[1] = r + i; process(&j, 1); }
			j.tmpBuffer[0] = l; j.tmpBuffer[1] = r;
		}
		else
			process(&j, BLOCK);
		if (b >= BLOCKS - 2)
			for (int i = 0; i < BLOCK; i++) { fwrite(&j.tmpBuffer[0][i], 4, 1, out); fwrite(&j.tmpBuffer[1][i], 4, 1, out); }
	}
	fclose(out);
	return 0;
}
