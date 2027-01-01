/* Prints reference output for `src/dsp` tests. The marked functions are JamesDSP's own
 * (ThePBone/JamesDSPManager 1b9f89d, GPLv2: Effects/multimodalEQ.c, Effects/dynamic.c,
 * jdspController.c), copied unchanged; the rest only supplies the state they use.
 *
 * aarch64-linux-android26-clang -O2 -ffp-contract=off main.c -lm -o dspref
 * adb push dspref /data/local/tmp && adb exec-out /data/local/tmp/dspref > eq_limiter_48k.f32
 */
#include <float.h>
#include <math.h>
#include <stdint.h>
#include <stdio.h>
#include <string.h>
#define NUMPTS 15
#define MAXSECTIONS 6
#define N ((NUMPTS - 1) * MAXSECTIONS)
#define max(a, b) ((a) > (b) ? (a) : (b))
typedef struct {
	float fs, *tmpBuffer[2], postGain;
	struct { float threshold, relCoef, envOverThreshold; } limiter;
	struct {
		int operatingMode, order, nSec;
		float c1[N], c2[N], d0[N], d1[N], z1_AL[N], z2_AL[N], z1_AR[N], z2_AR[N], overallGain;
		char sec[NUMPTS - 1];
		int conv;
	} mEQ;
} JamesDSPLib;
#define FFTConvolver2x2Process(...) ((void)0)

/* --- JamesDSP --- */
void JLimiterSetCoefficients(JamesDSPLib *jdsp, double thresholddB, double msRelease)
{
	if (msRelease < 1.5)
		msRelease = 1.5;
	jdsp->limiter.relCoef = (float)exp(-1000.0 / (msRelease * round((double)jdsp->fs)));
	jdsp->limiter.threshold = (float)pow(10.0, thresholddB / 20.0);
}
void JLimiterInit(JamesDSPLib *jdsp)
{
	jdsp->limiter.envOverThreshold = 0.0f;
}
unsigned int HSHOSVF(double fs, double fc, unsigned int filterOrder, double gain, double overallGainDb, float *c1, float *c2, float *d0, float *d1, float *overallGain)
{
	*overallGain = (float)pow(10.0, overallGainDb / 20.0);
	if (fabs(gain) < 8.0 * DBL_EPSILON)
		return 0;
	unsigned int L = filterOrder >> 1;
	double Dw = M_PI * (fc / fs - 0.5);
	double GB = pow(10.0, ((1.0 / sqrt(2.0)) * gain / 20.0));
	double G = pow(10.0, gain / 20.0);
	double gR = (G * G - GB * GB) / (GB * GB - 1);
	double reci1Ord = 1.0 / filterOrder;
	double ratOrd = pow(gR, reci1Ord);
	double ntD = tan(Dw);
	double ntD2 = ntD * ntD;
	double stD = sin(Dw);
	double ctD = cos(Dw);
	double ratRO = pow(gR, 1.0 / (2 * filterOrder));
	double gP1 = pow(G, 1.0 / filterOrder);
	double gP2 = pow(G, 2.0 / filterOrder);
	for (unsigned int i = 0; i < L; i++)
	{
		double si = sin((2 * (i + 1) - 1.0) * M_PI / (2.0 * filterOrder));
		c1[i] = (float)(2.0 - 2.0 * (ntD2 - ratOrd) / (ntD2 + ratOrd - 2.0 * ratRO * ntD * si));
		c2[i] = (float)((ratRO * ctD) / (ratRO * ctD - si * stD));
		d0[i] = (float)((ratOrd + gP2 * ntD2 - 2.0 * gP1 * ratRO * ntD * si) / (ntD2 + ratOrd - 2.0 * ratRO * ntD * si));
		d1[i] = (float)((ratRO * ctD - gP1 * si * stD) / (ratRO * ctD - si * stD));
	}
	return L;
}
void MultimodalEqualizerProcess(JamesDSPLib *jdsp, size_t n)
{
	if (!jdsp->mEQ.operatingMode)
		FFTConvolver2x2Process(&jdsp->mEQ.conv, jdsp->tmpBuffer[0], jdsp->tmpBuffer[1], jdsp->tmpBuffer[0], jdsp->tmpBuffer[1], (unsigned int)n);
	else
	{
		for (size_t smp = 0; smp < n; smp++)
		{
			float x1 = jdsp->tmpBuffer[0][smp];
			float x2 = jdsp->tmpBuffer[1][smp];
			for (int i = 0; i < NUMPTS - 1; i++)
			{
				for (char j = 0; j < jdsp->mEQ.sec[i]; j++)
				{
					float y1 = x1 - jdsp->mEQ.z1_AL[i * jdsp->mEQ.nSec + j] - jdsp->mEQ.z2_AL[i * jdsp->mEQ.nSec + j];
					x1 = jdsp->mEQ.d0[i * jdsp->mEQ.nSec + j] * y1 + jdsp->mEQ.d1[i * jdsp->mEQ.nSec + j] * jdsp->mEQ.z1_AL[i * jdsp->mEQ.nSec + j] + jdsp->mEQ.z2_AL[i * jdsp->mEQ.nSec + j];
					jdsp->mEQ.z2_AL[i * jdsp->mEQ.nSec + j] = jdsp->mEQ.z2_AL[i * jdsp->mEQ.nSec + j] + jdsp->mEQ.c2[i * jdsp->mEQ.nSec + j] * jdsp->mEQ.z1_AL[i * jdsp->mEQ.nSec + j];
					jdsp->mEQ.z1_AL[i * jdsp->mEQ.nSec + j] = jdsp->mEQ.z1_AL[i * jdsp->mEQ.nSec + j] + jdsp->mEQ.c1[i * jdsp->mEQ.nSec + j] * y1;
					float y2 = x2 - jdsp->mEQ.z1_AR[i * jdsp->mEQ.nSec + j] - jdsp->mEQ.z2_AR[i * jdsp->mEQ.nSec + j];
					x2 = jdsp->mEQ.d0[i * jdsp->mEQ.nSec + j] * y2 + jdsp->mEQ.d1[i * jdsp->mEQ.nSec + j] * jdsp->mEQ.z1_AR[i * jdsp->mEQ.nSec + j] + jdsp->mEQ.z2_AR[i * jdsp->mEQ.nSec + j];
					jdsp->mEQ.z2_AR[i * jdsp->mEQ.nSec + j] = jdsp->mEQ.z2_AR[i * jdsp->mEQ.nSec + j] + jdsp->mEQ.c2[i * jdsp->mEQ.nSec + j] * jdsp->mEQ.z1_AR[i * jdsp->mEQ.nSec + j];
					jdsp->mEQ.z1_AR[i * jdsp->mEQ.nSec + j] = jdsp->mEQ.z1_AR[i * jdsp->mEQ.nSec + j] + jdsp->mEQ.c1[i * jdsp->mEQ.nSec + j] * y2;
				}
			}
			jdsp->tmpBuffer[0][smp] = x1 * jdsp->mEQ.overallGain;
			jdsp->tmpBuffer[1][smp] = x2 * jdsp->mEQ.overallGain;
		}
	}
}
static void Output(JamesDSPLib *jdsp, size_t n)
{
	for (size_t i = 0; i < n; i++)
	{
		float xL = jdsp->tmpBuffer[0][i] * jdsp->postGain;
		float xR = jdsp->tmpBuffer[1][i] * jdsp->postGain;
		float rect1 = fabsf(xL);
		float rect2 = fabsf(xR);
		float maxLR = max(rect1, rect2);
		if (maxLR < jdsp->limiter.threshold)
			maxLR = jdsp->limiter.threshold;
		if (maxLR > jdsp->limiter.envOverThreshold)
			jdsp->limiter.envOverThreshold = maxLR;
		else
			jdsp->limiter.envOverThreshold = maxLR + jdsp->limiter.relCoef * (jdsp->limiter.envOverThreshold - maxLR);
		float gR = jdsp->limiter.threshold / jdsp->limiter.envOverThreshold;
		rect1 = xL * gR;
		rect2 = xR * gR;
		jdsp->tmpBuffer[0][i] = rect1;
		jdsp->tmpBuffer[1][i] = rect2;
	}
}
/* --- end --- */

#define FRAMES 4096
int main(void)
{
	static JamesDSPLib d;
	static float left[FRAMES], right[FRAMES];
	double freq[NUMPTS] = { 25.0, 40.0, 63.0, 100.0, 160.0, 250.0, 400.0, 630.0, 1000.0, 1600.0, 2500.0, 4000.0, 6300.0, 10000.0, 16000.0 };
	double gains[NUMPTS] = { 6, 5, 4, 2, 0, -3, -3, 0, 1.5, 3, 3, 0, -6, 8, 12 };
	uint32_t s = 1;
	for (int i = 0; i < FRAMES; i++)
	{
		s = s * 1664525u + 1013904223u; left[i] = (s >> 8) / 8388608.0f - 1.0f;
		s = s * 1664525u + 1013904223u; right[i] = (s >> 8) / 8388608.0f - 1.0f;
	}
	d.fs = 48000; d.tmpBuffer[0] = left; d.tmpBuffer[1] = right; d.postGain = 1.0f;
	JLimiterInit(&d);
	JLimiterSetCoefficients(&d, -(double)(FLT_EPSILON * 10.0f), 100.0);
	/* As MultimodalEqualizerAxisInterpolation does for operatingMode 1. */
	d.mEQ.operatingMode = 1; d.mEQ.order = 4; d.mEQ.nSec = 2;
	for (int i = 0; i < NUMPTS - 1; i++)
	{
		float dummy;
		int at = i * d.mEQ.nSec;
		d.mEQ.sec[i] = HSHOSVF(d.fs, i ? (freq[i + 1] + freq[i]) * 0.5 : freq[i], d.mEQ.order, gains[i + 1] - gains[i], i ? 0.0 : gains[i],
			d.mEQ.c1 + at, d.mEQ.c2 + at, d.mEQ.d0 + at, d.mEQ.d1 + at, i ? &dummy : &d.mEQ.overallGain);
	}
	MultimodalEqualizerProcess(&d, FRAMES);
	Output(&d, FRAMES);
	for (int i = 0; i < FRAMES; i++)
	{
		fwrite(&left[i], 4, 1, stdout);
		fwrite(&right[i], 4, 1, stdout);
	}
	return 0;
}
