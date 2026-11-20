/*
 * Created for Adelaide University COMP3011 Assignment 3.
 *
 * Authors:
 *   1. Thai Le, a1919965
 *
 * Copyright 2026 Thai Le
 */
// Written by Claude to speed up the testing process
package comp3011.subtitleserver.cache;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.function.Supplier;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import comp3011.subtitleserver.TestWav;
import comp3011.subtitleserver.transcription.Transcript;

/**
 * An excerpt of audio already transcribed is answered from the cache at the right times, however it is cut or scaled,
 * while audio that differs anywhere, or runs on past what was heard, still goes upstream.
 */
class ExcerptCacheTest {

    // -= Variables =-
    private static final int RATE = 16_000;
    private static final short[] MEDIA = speechLike(1, 40);
    private static final Transcript FRESH = new Transcript(1, 1, List.of(), List.of());

    @TempDir
    Path folder;

    // -= Set-up =-
    // Two overlapping windows, as the player sends them, with a word every second of media
    @BeforeEach
    void firstViewing() {
        TranscriptCache cache = cache();
        cache.getOrTranscribe(wav(MEDIA, 0, 14), () -> transcript(0, 14));
        cache.getOrTranscribe(wav(MEDIA, 12, 14), () -> transcript(12, 14));
    }

    // -= Helpers =-
    private TranscriptCache cache() {
        return new TranscriptCache(new TranscriptFiles(folder.toString()), "whisper-1", "prompt");
    }

    private static short[] speechLike(long seed, int seconds) {
        Random random = new Random(seed);
        short[] samples = new short[seconds * RATE];
        double loudness = 0;
        double previous = 0;
        double colour = 0;
        for (int i = 0; i < samples.length; i++) {
            if (i % 1_600 == 0) {
                loudness = random.nextInt(5) == 0 ? 20 : 300 + random.nextInt(8_000);
                colour = random.nextDouble();
            }
            double next = random.nextGaussian() * loudness / 3;
            previous = colour * previous + (1 - colour) * next;
            samples[i] = (short) Math.max(-32_000, Math.min(32_000, previous));
        }
        return samples;
    }

    private static byte[] wav(short[] media, double fromSeconds, double seconds) {
        byte[] wav = TestWav.silence((int) (seconds * RATE));
        ByteBuffer samples = ByteBuffer.wrap(wav).order(ByteOrder.LITTLE_ENDIAN);
        for (int i = 0; i < (int) (seconds * RATE); i++) {
            samples.putShort(44 + 2 * i, media[(int) (fromSeconds * RATE) + i]);
        }
        return wav;
    }

    private static Transcript transcript(int from, int seconds) {
        List<Transcript.Word> words = new ArrayList<>();
        StringBuilder text = new StringBuilder();
        for (int second = 0; second < seconds; second++) {
            words.add(new Transcript.Word("w" + (from + second), second + 0.2, second + 0.6));
            text.append("w").append(from + second).append(". ");
        }
        return new Transcript(seconds, seconds,
                List.of(new Transcript.Segment(0, seconds, text.toString().strip(), 0.1, -0.2)), words);
    }

    private static Supplier<Transcript> upstream() {
        return () -> FRESH;
    }

    // -= Tests =-
    @Test
    void anExcerptAcrossTwoWindowsIsServedWithItsWordsMovedToTheExcerptsTimes() {
        TranscriptCache.Lookup found = cache().getOrTranscribe(wav(MEDIA, 5.337, 14), upstream());

        assertThat(found.cached()).isTrue();
        List<Transcript.Word> words = found.transcript().words();
        assertThat(words).extracting(Transcript.Word::word).containsExactly("w5", "w6", "w7", "w8", "w9", "w10",
                "w11", "w12", "w13", "w14", "w15", "w16", "w17", "w18");
        for (Transcript.Word word : words.subList(1, words.size())) {
            double expected = Integer.parseInt(word.word().substring(1)) + 0.2 - 5.337;
            assertThat(word.start()).isCloseTo(expected, org.assertj.core.data.Offset.offset(0.02));
        }
        assertThat(found.transcript().segments().getFirst().text()).contains("w6. w7.");
    }

    @Test
    void aQuieterCopyOfAnExcerptStillMatches() {
        short[] quieter = MEDIA.clone();
        for (int i = 0; i < quieter.length; i++) {
            quieter[i] = (short) (quieter[i] / 2);
        }

        assertThat(cache().getOrTranscribe(wav(quieter, 9.004, 11), upstream()).cached()).isTrue();
    }

    @Test
    void oneSecondOfDifferentSoundMeansTranscribingAgain() {
        short[] edited = MEDIA.clone();
        System.arraycopy(speechLike(9, 1), 0, edited, 9 * RATE, RATE);

        assertThat(cache().getOrTranscribe(wav(edited, 5, 12), upstream()).cached()).isFalse();
    }

    @Test
    void differentAudioIsNeverMatched() {
        assertThat(cache().getOrTranscribe(wav(speechLike(2, 14), 0, 14), upstream()).cached()).isFalse();
    }

    @Test
    void audioRunningOnPastWhatWasHeardIsTranscribed() {
        assertThat(cache().getOrTranscribe(wav(MEDIA, 20, 14), upstream()).cached()).isFalse();
    }
}
