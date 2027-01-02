package com.sandrone.cs2footsteps.audio;

import com.sandrone.cs2footsteps.Cs2Footsteps;
import it.unimi.dsi.fastutil.floats.FloatArrayList;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.sounds.JOrbisAudioStream;
import net.minecraft.client.sounds.SoundEngineExecutor;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.phys.Vec3;
import org.lwjgl.openal.*;
import org.lwjgl.system.MemoryUtil;

public final class Pipeline {
    private static final Pipeline INSTANCE = new Pipeline();
    private static volatile boolean enabled = Boolean.parseBoolean(System.getProperty("cs2footsteps.pipeline", "true"));
    private static final boolean DIAGNOSTICS = Boolean.getBoolean("cs2footsteps.audioDiagnostics");
    private static final int MAX_SAMPLES = 4_000_000;
    private static final long CACHE_SAMPLES = 8_000_000L;

    // The decoder owns the sample cache. Only SoundEngineExecutor touches active and OpenAL.
    private final ArrayList<Task> pending = new ArrayList<>();
    private final LinkedHashMap<ResourceLocation, Pcm> cache = new LinkedHashMap<>(32, .75f, true);
    private final ArrayList<Voice> active = new ArrayList<>();
    private long cachedSamples;
    private volatile SoundEngineExecutor executor;
    private Thread thread;
    private Task decoding;
    private volatile boolean paused;

    private record Pcm(float[] data, int rate, int channels) {}
    private record Prepared(short[] data, int rate, int channels) {}
    public record Layer(ResourceLocation clip, float gain) {}
    private record Task(ResourceLocation event, SoundSource category, ResourceLocation clip, float baseGain, java.util.List<Layer> additions,
                        Vec3 position, boolean relative,
                        float gain, float pitch, double cutoff, double direct, double reflections, double roomSize, double priority,
                        Runnable fallback, float maxDistance, Ticket ticket) {
        void finish() { if (ticket != null) ticket.state = Ticket.State.FINISHED; }
    }
    private record Voice(int source, int buffer, Task task) {}

    /** One footstep, including its queue and decode time. A deliberate stop never requests vanilla replay. */
    public static final class Ticket {
        private enum State { LIVE, FAILED, FINISHED }
        private volatile State state = State.LIVE;
        public boolean failed() { return state == State.FAILED; }
        public boolean finished() { return state == State.FINISHED; }

        public void stop() {
            state = State.FINISHED;
            INSTANCE.stop(task -> task.ticket == this, false);
        }
    }

    private Pipeline() {}

    public static Pipeline get() { return INSTANCE; }
    public static boolean enabled() { return enabled; }
    public static void setEnabled(boolean value) {
        enabled = value;
        if (value) INSTANCE.start();
        else INSTANCE.stopAll();
    }

    public boolean available() { return executor != null && enabled && !paused; }

    public synchronized void attach(SoundEngineExecutor soundExecutor) {
        executor = soundExecutor;
        paused = false;
        start();
    }

    private synchronized void start() {
        if (!enabled || thread != null || executor == null) return;
        thread = new Thread(this::run, "cs2-audio");
        thread.setDaemon(true);
        thread.start();
    }

    public boolean playStep(ResourceLocation event, ResourceLocation clip, Vec3 position, boolean relative, float gain,
                            float pitch, Acoustics.Mix mix, double priority, Ticket ticket) {
        return enqueue(new Task(event, SoundSource.PLAYERS, clip, 1, java.util.List.of(), position, relative, gain, pitch,
                mix.cutoff(), relative ? 1 : mix.direct(), mix.reflections(), mix.roomSize(), priority, null, 0, ticket));
    }

    public boolean playLayers(ResourceLocation event, SoundSource source, ResourceLocation clip, float baseGain,
                              java.util.List<Layer> additions, Vec3 position, boolean relative, float gain, float pitch,
                              double cutoff, double direct, double reflections, double roomSize, double priority, Runnable fallback,
                              float maxDistance) {
        return enqueue(new Task(event, source, clip, baseGain, java.util.List.copyOf(additions), position, relative,
                gain, pitch, cutoff, direct, reflections, roomSize, priority, fallback, maxDistance, null));
    }

    private boolean enqueue(Task task) {
        synchronized (pending) {
            if (!available()) return false;
            int index = AudioPriority.slot(pending, AudioPriority.MAX_PENDING, task.priority, Task::priority);
            if (index == AudioPriority.REJECT) {
                // A budget rejection is handled, not an invitation to bypass the budget via vanilla.
                task.finish();
                return true;
            }
            if (index >= 0) pending.remove(index).finish();
            pending.add(task);
            pending.notifyAll();
            return true;
        }
    }

    public void stop(ResourceLocation event, SoundSource category) {
        stop(task -> (event == null || event.equals(task.event)) && (category == null || category == task.category), false);
    }

    // Vanilla stopAll flushes (and drops) queued sound tasks. Release our sources before that barrier.
    public void stopAll() {
        stop(task -> true, true);
    }

    private void stop(java.util.function.Predicate<Task> matches, boolean awaitRelease) {
        synchronized (pending) {
            for (int i = pending.size() - 1; i >= 0; --i) {
                if (matches.test(pending.get(i))) pending.remove(i).finish();
            }
            if (decoding != null && matches.test(decoding)) {
                decoding.finish();
                decoding = null;
                pending.notifyAll();
            }
        }
        var sound = executor;
        if (sound == null) return;
        Runnable releaseMatches = () -> {
            for (int i = active.size() - 1; i >= 0; --i) {
                if (matches.test(active.get(i).task)) release(i);
            }
        };
        if (awaitRelease) sound.submit(releaseMatches).join();
        else sound.execute(releaseMatches);
    }

    public synchronized void shutdown() {
        if (executor == null) return;
        paused = true;
        if (thread != null) {
            thread.interrupt();
            boolean interrupted = false;
            while (thread.isAlive()) {
                try {
                    thread.join();
                } catch (InterruptedException e) {
                    interrupted = true;
                }
            }
            if (interrupted) Thread.currentThread().interrupt();
            thread = null;
        }
        stopAll();
        executor = null;
        cache.clear();
        cachedSamples = 0;
    }

    public void pause(boolean value) {
        paused = value;
        synchronized (pending) { pending.notifyAll(); }
        var sound = executor;
        if (sound != null) sound.execute(() -> {
            for (var voice : active) {
                int state = AL10.alGetSourcei(voice.source, AL10.AL_SOURCE_STATE);
                if (value && state == AL10.AL_PLAYING) AL10.alSourcePause(voice.source);
                else if (!value && state == AL10.AL_PAUSED) AL10.alSourcePlay(voice.source);
            }
        });
    }

    public void updateVolumes() {
        var sound = executor;
        if (sound != null) sound.execute(() -> {
            for (var voice : active) AL10.alSourcef(voice.source, AL10.AL_GAIN, volume(voice.task));
        });
    }

    public void tick() {
        var sound = executor;
        if (sound != null && enabled && !paused) sound.execute(this::reclaim);
    }

    private static float volume(Task task) {
        float category = task.category == SoundSource.MASTER ? 1
                : Minecraft.getInstance().options.getSoundSourceVolume(task.category);
        return Math.clamp(task.gain * category, 0, 1);
    }

    private void run() {
        try {
            while (!Thread.currentThread().isInterrupted()) {
                Task task;
                synchronized (pending) {
                    while (paused || pending.isEmpty() || decoding != null) pending.wait();
                    task = pending.remove(AudioPriority.next(pending, Task::priority));
                    decoding = task;
                }
                try {
                    var pcm = prepare(task);
                    executor.execute(() -> playPrepared(task, pcm));
                } catch (Exception | LinkageError failure) {
                    synchronized (pending) {
                        if (decoding == task) {
                            decoding = null;
                            fallback(task, failure);
                        }
                    }
                }
            }
        } catch (InterruptedException shutdown) {
            Thread.currentThread().interrupt();
        }
    }

    private static void fallback(Task task, Throwable failure) {
        diagnostic("fallback", task.event, task.clip, failure.toString());
        if (task.ticket != null) {
            if (!task.ticket.finished()) task.ticket.state = Ticket.State.FAILED;
        } else if (task.fallback != null) Minecraft.getInstance().execute(task.fallback);
    }

    private Prepared prepare(Task task) throws IOException {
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
        var mixed = process(pcm, task.relative, task.cutoff, task.direct, task.reflections, task.roomSize);
        var samples = new short[mixed.data.length];
        for (int i = 0; i < samples.length; i++) samples[i] = (short)(Math.clamp(mixed.data[i], -1f, 1f) * 32767f);
        return new Prepared(samples, mixed.rate, mixed.channels);
    }

    /** SoundEngineExecutor only. Validate the source before committing to the single play call. */
    private void playPrepared(Task task, Prepared prepared) {
        synchronized (pending) {
            if (decoding != task) return;
            decoding = null;
            pending.notifyAll();
        }
        if (!available() || task.ticket != null && task.ticket.finished()) {
            task.finish();
            return;
        }
        reclaim();
        int index = AudioPriority.slot(active, AudioPriority.MAX_SOURCES, task.priority, voice -> voice.task.priority);
        if (index == AudioPriority.REJECT) {
            task.finish();
            return;
        }
        if (index >= 0) release(index);
        int buffer = 0;
        int source = 0;
        boolean submitted = false;
        boolean playing = false;
        try {
            buffer = AL10.alGenBuffers();
            if (buffer == 0) throw new IOException("OpenAL buffer unavailable");
            var data = MemoryUtil.memAllocShort(prepared.data.length);
            try {
                data.put(prepared.data).flip();
                AL10.alBufferData(buffer, prepared.channels == 2 ? AL10.AL_FORMAT_STEREO16 : AL10.AL_FORMAT_MONO16, data, prepared.rate);
            } finally {
                MemoryUtil.memFree(data);
            }
            source = AL10.alGenSources();
            if (source == 0) throw new IOException("OpenAL source unavailable");
            AL10.alSourcei(source, AL10.AL_BUFFER, buffer);
            AL10.alSourcef(source, AL10.AL_GAIN, volume(task));
            AL10.alSourcef(source, AL10.AL_PITCH, Math.clamp(task.pitch, .25f, 4f));
            AL10.alSourcei(source, AL10.AL_SOURCE_RELATIVE, task.relative ? AL10.AL_TRUE : AL10.AL_FALSE);
            var pos = task.relative ? Vec3.ZERO : task.position;
            AL10.alSource3f(source, AL10.AL_POSITION, (float)pos.x, (float)pos.y, (float)pos.z);
            // Vanilla enables per-source distance models. Never change the global model.
            AL10.alSourcei(source, AL10.AL_DISTANCE_MODEL, task.maxDistance > 0 ? AL11.AL_LINEAR_DISTANCE_CLAMPED : AL10.AL_NONE);
            if (task.maxDistance > 0) {
                AL10.alSourcef(source, AL10.AL_REFERENCE_DISTANCE, 1f);
                AL10.alSourcef(source, AL10.AL_MAX_DISTANCE, task.maxDistance);
                AL10.alSourcef(source, AL10.AL_ROLLOFF_FACTOR, 1f);
            } else {
                AL10.alSourcef(source, AL10.AL_ROLLOFF_FACTOR, 0);
            }
            // Never consume the context's shared error flag. Only this source can tell us if it is ready.
            if (AL10.alGetSourcei(source, AL10.AL_BUFFER) != buffer
                    || AL10.alGetBufferi(buffer, AL10.AL_SIZE) <= 0) throw new IOException("OpenAL rejected PCM");
            if (task.ticket != null && task.ticket.finished()) return;
            submitted = true;
            AL10.alSourcePlay(source);
            active.add(new Voice(source, buffer, task));
            playing = true;
            diagnostic("play", task.event, task.clip, prepared.rate + " Hz / " + prepared.channels + " ch");
        } catch (IOException | RuntimeException | LinkageError failure) {
            if (!submitted) fallback(task, failure);
            else if (!playing) task.finish();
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
        voice.task.finish();
        AL10.alSourceStop(voice.source);
        AL10.alDeleteSources(voice.source);
        AL10.alDeleteBuffers(voice.buffer);
        diagnostic("stop", voice.task.event, voice.task.clip, "");
    }

    static void diagnostic(String action, ResourceLocation event, ResourceLocation clip, String reason) {
        if (DIAGNOSTICS) Cs2Footsteps.LOGGER.info("CS2 audio {} event={} clip={} {}", action, event, clip, reason);
    }
}