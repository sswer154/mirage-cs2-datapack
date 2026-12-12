package com.sandrone.cs2footsteps.audio;

import com.sandrone.cs2footsteps.Cs2Footsteps;
import it.unimi.dsi.fastutil.floats.FloatArrayList;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.sounds.JOrbisAudioStream;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.phys.Vec3;
import org.lwjgl.openal.*;
import org.lwjgl.system.MemoryUtil;

public final class Pipeline {
    private static final Pipeline INSTANCE = new Pipeline();
    private static volatile boolean enabled = Boolean.parseBoolean(System.getProperty("cs2footsteps.pipeline", "true"));
    private static final boolean DIAGNOSTICS = Boolean.getBoolean("cs2footsteps.audioDiagnostics");
    private static final int MAX_SOURCES = 16;
    private static final int MAX_PENDING = 32;
    private static final int MAX_SAMPLES = 4_000_000;
    private static final long CACHE_SAMPLES = 8_000_000L;

    private final ArrayDeque<Task> pending = new ArrayDeque<>();
    private final ConcurrentLinkedQueue<Runnable> controls = new ConcurrentLinkedQueue<>();
    private final LinkedHashMap<ResourceLocation, Pcm> cache = new LinkedHashMap<>(32, .75f, true);
    private final ArrayList<Voice> active = new ArrayList<>();
    private long cachedSamples;
    private Thread thread;
    private volatile boolean ready;
    private volatile Listener listener;
    private volatile boolean paused;

    private record Listener(Vec3 position, Vec3 forward, Vec3 up) {}
    private record Pcm(float[] data, int rate, int channels) {}
    public record Layer(ResourceLocation clip, float gain) {}
    private record Task(ResourceLocation event, SoundSource category, ResourceLocation clip, float baseGain, java.util.List<Layer> additions,
                        Vec3 position, boolean relative,
                        float gain, float pitch, double cutoff, double direct, double reflections, double roomSize, int priority, Runnable fallback,
                        float maxDistance) {}
    private record Voice(int source, int buffer, Task task) {}

    private Pipeline() {}

    public static Pipeline get() { return INSTANCE; }
    public static boolean enabled() { return enabled; }
    public static void setEnabled(boolean value) {
        enabled = value;
        if (value) INSTANCE.start();
        else INSTANCE.stop(null, null);
    }

    public boolean available() { return ready; }

    public synchronized void start() {
        if (!enabled || thread != null) return;
        thread = new Thread(this::run, "cs2-audio");
        thread.setDaemon(true);
        thread.start();
    }

    public void updateListener(Camera camera) {
        if (!camera.isInitialized()) return;
        var next = new Listener(camera.getPosition(), Vec3.directionFromRotation(camera.getXRot(), camera.getYRot()),
                Vec3.directionFromRotation(camera.getXRot() - 90, camera.getYRot()));
        if (!next.equals(listener)) listener = next;
    }

    public boolean play(ResourceLocation event, SoundSource source, ResourceLocation clip, Vec3 position, boolean relative,
                        float gain, float pitch, double cutoff, double direct, double reflections, int priority, Runnable fallback) {
        return play(event, source, clip, position, relative, gain, pitch, cutoff, direct, reflections, 0.55, priority, fallback);
    }

    public boolean play(ResourceLocation event, SoundSource source, ResourceLocation clip, Vec3 position, boolean relative,
                        float gain, float pitch, double cutoff, double direct, double reflections, double roomSize, int priority, Runnable fallback) {
        return playLayers(event, source, clip, 1, java.util.List.of(), position, relative, gain, pitch,
                cutoff, direct, reflections, roomSize, priority, fallback, 0);
    }

    public boolean playLayers(ResourceLocation event, SoundSource source, ResourceLocation clip, java.util.List<Layer> additions,
                              Vec3 position, boolean relative, float gain, float pitch, double cutoff, double direct,
                              double reflections, int priority, Runnable fallback) {
        return playLayers(event, source, clip, 1, additions, position, relative, gain, pitch, cutoff, direct,
                reflections, priority, fallback);
    }

    public boolean playLayers(ResourceLocation event, SoundSource source, ResourceLocation clip, float baseGain,
                              java.util.List<Layer> additions, Vec3 position, boolean relative, float gain, float pitch,
                              double cutoff, double direct, double reflections, int priority, Runnable fallback) {
        return playLayers(event, source, clip, baseGain, additions, position, relative, gain, pitch,
                cutoff, direct, reflections, 0.55, priority, fallback, 0);
    }

    public boolean playLayers(ResourceLocation event, SoundSource source, ResourceLocation clip, float baseGain,
                              java.util.List<Layer> additions, Vec3 position, boolean relative, float gain, float pitch,
                              double cutoff, double direct, double reflections, int priority, Runnable fallback,
                              float maxDistance) {
        return playLayers(event, source, clip, baseGain, additions, position, relative, gain, pitch,
                cutoff, direct, reflections, 0.55, priority, fallback, maxDistance);
    }

    public boolean playLayers(ResourceLocation event, SoundSource source, ResourceLocation clip, float baseGain,
                              java.util.List<Layer> additions, Vec3 position, boolean relative, float gain, float pitch,
                              double cutoff, double direct, double reflections, double roomSize, int priority, Runnable fallback,
                              float maxDistance) {
        synchronized (pending) {
            if (!ready || !enabled || paused || pending.size() >= MAX_PENDING) {
                diagnostic("fallback", event, clip, "unavailable, paused or queue full");
                return false;
            }
            pending.add(new Task(event, source, clip, baseGain, java.util.List.copyOf(additions), position, relative,
                    gain, pitch, cutoff, direct, reflections, roomSize, priority, fallback, maxDistance));
            return true;
        }
    }

    public void stop(ResourceLocation event, SoundSource category) {
        synchronized (pending) {
            pending.removeIf(task -> matches(task, event, category));
            if (ready) controls.add(() -> {
                for (int index = active.size() - 1; index >= 0; index--) {
                    if (matches(active.get(index).task, event, category)) release(index);
                }
            });
        }
    }

    private static boolean matches(Task task, ResourceLocation event, SoundSource category) {
        return (event == null || event.equals(task.event)) && (category == null || category == task.category);
    }

    public void reload() {
        stop(null, null);
        if (ready) controls.add(() -> {
            cache.clear();
            cachedSamples = 0;
        });
    }

    public void shutdown() {
        synchronized (this) {
            if (thread != null) thread.interrupt();
        }
    }

    public void pause(boolean value) {
        paused = value;
        if (ready) controls.add(() -> {
            for (var voice : active) {
                if (value) AL10.alSourcePause(voice.source);
                else AL10.alSourcePlay(voice.source);
            }
        });
    }

    public void updateVolumes() {
        if (ready) controls.add(() -> {
            for (var voice : active) AL10.alSourcef(voice.source, AL10.AL_GAIN, volume(voice.task));
        });
    }

    private static float volume(Task task) {
        var options = Minecraft.getInstance().options;
        float master = options.getSoundSourceVolume(SoundSource.MASTER);
        float category = task.category == SoundSource.MASTER ? 1 : options.getSoundSourceVolume(task.category);
        return Math.clamp(task.gain * master * category, 0, 1);
    }

    private void run() {
        long device = 0;
        long context = 0;
        boolean current = false;
        try {
            device = ALC10.alcOpenDevice((ByteBuffer)null);
            if (device == 0) return;
            var caps = ALC.createCapabilities(device);
            if (!caps.ALC_EXT_thread_local_context) return;
            context = ALC10.alcCreateContext(device, (int[])null);
            if (context == 0 || !EXTThreadLocalContext.alcSetThreadContext(context)) return;
            current = true;
            AL.setCurrentThread(AL.createCapabilities(caps));
            AL10.alDistanceModel(0xD004); // AL_LINEAR_DISTANCE_CLAMPED
            ready = true;
            Listener previous = null;
            while (!Thread.currentThread().isInterrupted()) {
                Runnable control;
                while ((control = controls.poll()) != null) control.run();
                var view = listener;
                if (view != null && view != previous) {
                    var pos = view.position();
                    var face = view.forward();
                    var up = view.up();
                    AL10.alListener3f(AL10.AL_POSITION, (float)pos.x, (float)pos.y, (float)pos.z);
                    AL10.alListenerfv(AL10.AL_ORIENTATION, new float[]{(float)face.x, (float)face.y, (float)face.z,
                            (float)up.x, (float)up.y, (float)up.z});
                    previous = view;
                }
                reclaim();
                Task task;
                synchronized (pending) {
                    task = paused ? null : pending.poll();
                }
                if (task == null) {
                    Thread.sleep(4);
                    continue;
                }
                try {
                    render(task);
                } catch (Exception | LinkageError error) {
                    diagnostic("fallback", task.event, task.clip, error.toString());
                    fallback(task);
                }
            }
        } catch (InterruptedException shutdown) {
            Thread.currentThread().interrupt();
        } catch (RuntimeException | LinkageError failure) {
            Cs2Footsteps.LOGGER.warn("CS2 audio device stopped; using Minecraft audio", failure);
        } finally {
            synchronized (pending) {
                ready = false;
                if (!Thread.currentThread().isInterrupted()) for (var task : pending) fallback(task);
                pending.clear();
            }
            if (current) {
                while (!active.isEmpty()) release(active.size() - 1);
                AL.setCurrentThread(null);
                EXTThreadLocalContext.alcSetThreadContext(0);
            }
            if (context != 0) ALC10.alcDestroyContext(context);
            if (device != 0) ALC10.alcCloseDevice(device);
            controls.clear();
            cache.clear();
            cachedSamples = 0;
            synchronized (this) {
                thread = null;
            }
        }
    }

    private static void fallback(Task task) {
        if (task.fallback != null) Minecraft.getInstance().execute(task.fallback);
    }

    private void render(Task task) throws IOException {
        int index = -1;
        if (active.size() >= MAX_SOURCES) {
            index = 0;
            for (int i = 1; i < active.size(); i++) if (active.get(i).task.priority < active.get(index).task.priority) index = i;
            if (active.get(index).task.priority > task.priority) {
                diagnostic("limited", task.event, task.clip, "higher-priority sounds already playing");
                return;
            }
        }
        var pcm = sample(task.clip);
        if (!task.additions.isEmpty()) {
            var layers = new ArrayList<Pcm>();
            var gains = new ArrayList<Float>();
            layers.add(pcm);
            gains.add(task.baseGain);
            for (var addition : task.additions) {
                try {
                    layers.add(sample(addition.clip));
                    gains.add(addition.gain);
                } catch (IOException | RuntimeException failure) {
                    diagnostic("layer skipped", task.event, addition.clip, failure.toString());
                }
            }
            if (layers.size() > 1) pcm = mixLayers(layers, gains);
        }
        var prepared = process(pcm, task.relative, task.cutoff, task.direct, task.reflections, task.roomSize);
        if (index >= 0) release(index);
        int buffer = 0;
        int source = 0;
        boolean playing = false;
        try {
            AL10.alGetError();
            buffer = AL10.alGenBuffers();
            var data = MemoryUtil.memAllocShort(prepared.data.length);
            try {
                for (var v : prepared.data) data.put((short)(Math.clamp(v, -1f, 1f) * 32767f));
                data.flip();
                AL10.alBufferData(buffer, prepared.channels == 2 ? AL10.AL_FORMAT_STEREO16 : AL10.AL_FORMAT_MONO16, data, prepared.rate);
            } finally {
                MemoryUtil.memFree(data);
            }
            source = AL10.alGenSources();
            AL10.alSourcei(source, AL10.AL_BUFFER, buffer);
            AL10.alSourcef(source, AL10.AL_GAIN, volume(task));
            AL10.alSourcef(source, AL10.AL_PITCH, Math.clamp(task.pitch, .25f, 4f));
            AL10.alSourcei(source, AL10.AL_SOURCE_RELATIVE, task.relative ? AL10.AL_TRUE : AL10.AL_FALSE);
            var pos = task.relative ? Vec3.ZERO : task.position;
            AL10.alSource3f(source, AL10.AL_POSITION, (float)pos.x, (float)pos.y, (float)pos.z);
            if (task.maxDistance > 0) {
                AL10.alSourcef(source, AL10.AL_REFERENCE_DISTANCE, 1f);
                AL10.alSourcef(source, AL10.AL_MAX_DISTANCE, task.maxDistance);
                AL10.alSourcef(source, AL10.AL_ROLLOFF_FACTOR, 1f);
            } else {
                AL10.alSourcef(source, AL10.AL_ROLLOFF_FACTOR, 0);
            }
            AL10.alSourcePlay(source);
            if (AL10.alGetError() != AL10.AL_NO_ERROR) throw new IOException("OpenAL rejected source");
            active.add(new Voice(source, buffer, task));
            playing = true;
            diagnostic("play", task.event, task.clip, prepared.rate + " Hz / " + prepared.channels + " ch");
        } finally {
            if (!playing) {
                if (source != 0) AL10.alDeleteSources(source);
                if (buffer != 0) AL10.alDeleteBuffers(buffer);
            }
        }
    }

    private static Pcm mixLayers(java.util.List<Pcm> layers, java.util.List<Float> gains) {
        int mixRate = 48000;
        int size = Math.min(MAX_SAMPLES, layers.stream().mapToInt(layer ->
                (int)((long)layer.data.length / layer.channels * mixRate / layer.rate)).max().orElseThrow());
        var output = new float[size];
        for (int index = 0; index < layers.size(); index++) {
            var pcm = layers.get(index);
            float gain = gains.get(index);
            int frames = pcm.data.length / pcm.channels;
            int end = Math.min(size, (int)((long)frames * mixRate / pcm.rate));
            for (int i = 0; i < end; i++) {
                double sample = (double)i * pcm.rate / mixRate;
                int left = (int)sample;
                int right = Math.min(left + 1, frames - 1);
                float sum = 0;
                for (int ch = 0; ch < pcm.channels; ch++) {
                    float a = pcm.data[left * pcm.channels + ch];
                    float b = pcm.data[right * pcm.channels + ch];
                    sum += a + (b - a) * (float)(sample - left);
                }
                output[i] += gain * sum / pcm.channels;
            }
        }
        float peak = 0;
        for (float value : output) peak = Math.max(peak, Math.abs(value));
        if (peak > .88f) for (int i = 0; i < output.length; i++) output[i] *= .88f / peak;
        return new Pcm(output, mixRate, 1);
    }

    private Pcm sample(ResourceLocation clip) throws IOException {
        var found = cache.get(clip);
        if (found != null) return found;
        var decoded = decode(Minecraft.getInstance().getResourceManager().open(clip));
        while (cachedSamples + decoded.data.length > CACHE_SAMPLES && !cache.isEmpty()) {
            cachedSamples -= cache.pollFirstEntry().getValue().data.length;
        }
        cache.put(clip, decoded);
        cachedSamples += decoded.data.length;
        return decoded;
    }

    private static Pcm decode(java.io.InputStream input) throws IOException {
        try (input; var stream = new JOrbisAudioStream(input)) {
            var format = stream.getFormat();
            var floats = new FloatArrayList();
            while (stream.readChunk((float value) -> floats.add(value))) {
                if (floats.size() > MAX_SAMPLES) throw new IOException("Decoded audio exceeds size limit");
            }
            int channels = format.getChannels();
            int rate = (int)format.getSampleRate();
            if (channels < 1 || channels > 2 || rate < 8000 || floats.isEmpty() || floats.size() % channels != 0) {
                throw new IOException("Invalid or unsupported PCM format");
            }
            return new Pcm(floats.toFloatArray(), rate, channels);
        }
    }

    private static Pcm process(Pcm pcm, boolean relative, double cutoff, double direct, double reflections, double roomSize) {
        int channels = relative ? pcm.channels : 1;
        int stride = Math.max(1, (int)Math.ceil(pcm.rate / 48000.0));
        int rate = pcm.rate / stride;
        int frames = pcm.data.length / pcm.channels / stride;
        float[][] data = new float[channels][];
        for (int channel = 0; channel < channels; channel++) {
            var mono = new float[frames];
            var reflected = reflections > 0 ? new float[frames] : null;
            var highPass = new Biquad(Biquad.Type.HIGH_PASS, rate, 20, .707);
            var lowPass = new Biquad(Biquad.Type.LOW_PASS, rate, Math.clamp(cutoff, 100, rate * .45), .707);
            for (int frame = 0; frame < frames; frame++) {
                float value = 0;
                for (int part = 0; part < stride; part++) {
                    int base = (frame * stride + part) * pcm.channels;
                    value += channels < pcm.channels ? (pcm.data[base] + pcm.data[base + 1]) * .5f : pcm.data[base + channel];
                }
                float input = highPass.process(value / stride);
                mono[frame] = lowPass.process(input) * (float)direct;
                if (reflected != null) reflected[frame] = input;
            }
            if (reflected == null) data[channel] = mono;
            else {
                var mixed = Reverb.apply(reflected, rate, reflections, roomSize);
                double wetGain = Math.clamp(reflections, 0.0, 0.85);
                float dryComp = (float) (1.0 / Math.sqrt(1.0 + wetGain * wetGain * 0.35));
                for (int frame = 0; frame < frames; frame++) mixed[frame] += (mono[frame] - reflected[frame]) * dryComp;
                data[channel] = mixed;
            }
        }
        float[] output = new float[data[0].length * channels];
        for (int frame = 0; frame < data[0].length; frame++) for (int ch = 0; ch < channels; ch++) {
            output[frame * channels + ch] = data[ch][frame];
        }
        return new Pcm(output, rate, channels);
    }

    private void reclaim() {
        for (int i = active.size() - 1; i >= 0; i--) {
            int state = AL10.alGetSourcei(active.get(i).source, AL10.AL_SOURCE_STATE);
            if (state != AL10.AL_PLAYING && state != AL10.AL_PAUSED) release(i);
        }
    }

    private void release(int index) {
        var voice = active.remove(index);
        AL10.alSourceStop(voice.source);
        AL10.alDeleteSources(voice.source);
        AL10.alDeleteBuffers(voice.buffer);
        diagnostic("stop", voice.task.event, voice.task.clip, "");
    }

    static void diagnostic(String action, ResourceLocation event, ResourceLocation clip, String reason) {
        if (DIAGNOSTICS) Cs2Footsteps.LOGGER.info("CS2 audio {} event={} clip={} {}", action, event, clip, reason);
    }
}