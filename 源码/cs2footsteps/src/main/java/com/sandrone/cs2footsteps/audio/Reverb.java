package com.sandrone.cs2footsteps.audio;

/** 轻量 Schroeder 室内混响：早期反射 + 4 路阻尼梳状 + 2 路全通，按房间尺度自适应尾音。 */
public final class Reverb {
    private static final int[] BASE_COMBS = {1187, 1361, 1553, 1733};
    private static final int[] BASE_APS = {225, 556};

    private Reverb() {}

    public static float[] apply(float[] input, int rate, double amount) {
        return apply(input, rate, amount, 0.55);
    }

    public static float[] apply(float[] input, int rate, double amount, double roomSize) {
        if (input.length == 0 || amount <= 0) return input;
        double size = Math.clamp(roomSize, 0.0, 1.0);
        // 尾音随空间尺度在约 220ms（小房间）到 440ms（高顶厅堂）之间平滑变化，避免 85ms 硬截断。
        double tailSeconds = 0.22 + 0.22 * size;
        int tailSamples = Math.min((int) (rate * tailSeconds), rate / 2);
        float[] wet = new float[input.length + tailSamples];

        // 早期反射抽头：增强同室无遮挡时的空间边界感，保持直达声清晰。
        double erScale = 0.65 + 0.70 * size;
        int[] erMs = {9, 16, 26};
        float[] erGains = {0.30f, 0.21f, 0.14f};
        for (int e = 0; e < erMs.length; e++) {
            int offset = Math.max(1, (int) Math.round(erMs[e] * erScale * rate / 1000.0));
            float gain = erGains[e];
            int limit = Math.min(input.length, wet.length - offset);
            for (int i = 0; i < limit; i++) {
                wet[i + offset] += input[i] * gain;
            }
        }

        // 4 路低通阻尼梳状滤波器：小房间收尾快、高频阻尼重；高顶厅堂衰减更饱满。
        double delayScale = (0.72 + 0.56 * size) * rate / 44100.0;
        float feedback = (float) (0.64 + 0.17 * size);
        float damp = (float) (0.38 - 0.14 * size);
        float oneMinusDamp = 1.0f - damp;
        for (int c = 0; c < BASE_COMBS.length; c++) {
            int delay = Math.max(1, (int) Math.round(BASE_COMBS[c] * delayScale));
            float[] line = new float[delay];
            int index = 0;
            float filterState = 0f;
            for (int i = 0; i < wet.length; i++) {
                float src = i < input.length ? input[i] : 0f;
                float delayed = line[index];
                filterState = delayed * oneMinusDamp + filterState * damp;
                line[index] = src + filterState * feedback;
                wet[i] += delayed * 0.23f;
                index++;
                if (index == delay) index = 0;
            }
        }

        // 2 路全通扩散：抹平离散回声，使短促脚步尾音平滑自然。
        for (int a = 0; a < BASE_APS.length; a++) {
            int delay = Math.max(1, (int) Math.round(BASE_APS[a] * rate / 44100.0));
            float[] line = new float[delay];
            int index = 0;
            for (int i = 0; i < wet.length; i++) {
                float delayed = line[index];
                float value = wet[i] + delayed * 0.5f;
                line[index] = value;
                wet[i] = delayed - value * 0.5f;
                index++;
                if (index == delay) index = 0;
            }
        }

        // 末尾 25ms 平滑淡出，彻底消除截断爆音。
        int fade = Math.min(tailSamples, Math.max(64, rate / 40));
        int fadeStart = wet.length - fade;
        for (int i = fadeStart; i < wet.length; i++) {
            float t = (wet.length - i) / (float) fade;
            wet[i] *= t * t;
        }

        // 干湿平衡：保持直达声清晰度和方向感，轻微补偿湿声能量避免单纯拉大总音量。
        float wetGain = (float) Math.clamp(amount, 0.0, 0.85);
        float dryComp = (float) (1.0 / Math.sqrt(1.0 + wetGain * wetGain * 0.35));
        for (int i = 0; i < wet.length; i++) {
            float dry = i < input.length ? input[i] * dryComp : 0f;
            float mixed = dry + wet[i] * wetGain;
            if (mixed > 0.95f) mixed = 0.95f + 0.05f * (float) Math.tanh((mixed - 0.95f) * 4.0f);
            else if (mixed < -0.95f) mixed = -0.95f + 0.05f * (float) Math.tanh((mixed + 0.95f) * 4.0f);
            wet[i] = mixed;
        }
        return wet;
    }
}
