package com.sandrone.cs2footsteps.audio;

/** 轻量 Schroeder 混响：4 梳状 + 2 全通，用于室内湿声。 */
public final class Reverb {
    private Reverb() {}

    public static float[] apply(float[] input, int rate, double amount) {
        int[] combs = {1557, 1617, 1491, 1422};
        int[] aps = {225, 556};
        float[] out = new float[input.length + 4096];
        for (int c = 0; c < combs.length; c++) {
            int delay = Math.max(1, (int) (combs[c] * rate / 44100.0));
            float[] line = new float[delay];
            int index = 0;
            float damp = 0.25f;
            for (int i = 0; i < out.length; i++) {
                float src = i < input.length ? input[i] : 0f;
                float delayed = line[index];
                line[index] = src + delayed * 0.82f;
                out[i] += delayed * 0.25f;
                index = (index + 1) % delay;
            }
        }
        for (int a = 0; a < aps.length; a++) {
            int delay = Math.max(1, (int) (aps[a] * rate / 44100.0));
            float[] line = new float[delay];
            int index = 0;
            for (int i = 0; i < out.length; i++) {
                float delayed = line[index];
                float value = out[i] + delayed * 0.5f;
                line[index] = value;
                out[i] = delayed - value * 0.5f;
                index = (index + 1) % delay;
            }
        }
        for (int i = 0; i < out.length; i++) {
            float dry = i < input.length ? input[i] : 0f;
            out[i] = dry + out[i] * (float) amount;
        }
        return out;
    }
}
