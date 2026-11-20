/*
 * Created for Adelaide University COMP3011 Assignment 3.
 *
 * Authors:
 *   1. Thai Le, a1919965
 *
 * Copyright 2026 Thai Le
 */
package comp3011.subtitleserver.cache;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import comp3011.subtitleserver.transcription.SegmentFilter;
import comp3011.subtitleserver.transcription.Transcript;
import comp3011.subtitleserver.transcription.Transcript.Segment;
import comp3011.subtitleserver.transcription.Transcript.Word;

/**
 * Recognises an excerpt of audio that has already been transcribed and builds its transcript from those.
 *
 * <p><b>Rule:</b> an excerpt is answered only if matches cover all of it (0.3 s of codec padding allowed at either end,
 * no gaps), otherwise it is transcribed normally. Where two stored windows overlap, each word comes from the window it
 * lies deeper inside, as edge words are the least reliable. The search gives up after 0.5 s, so a large cache can never
 * hold up subtitles. Only real transcriptions are indexed. Thread-safe: immutable entries in a copy-on-write list,
 * searched without a lock.
 */
final class ExcerptIndex {

    private record Heard(AudioFingerprint audio, Transcript speech, List<String> punctuated) {
    }

    private record Found(Heard heard, AudioFingerprint.Match match) {

        boolean covers(int frame) {
            return frame >= match.from() && frame < match.to();
        }

        int depth(int frame) {
            int storedFrame = frame + match.offset();
            return Math.min(storedFrame, heard.audio().frames() - storedFrame);
        }
    }

    private record Placed(Word word, String display, Found source) {
    }

    // -= Variables =-
    private static final Logger log = LoggerFactory.getLogger(ExcerptIndex.class);
    private static final long SEARCH_BUDGET_NS = TimeUnit.MILLISECONDS.toNanos(500);
    private static final int EDGE_FRAMES = 30;
    private static final int LOOKAHEAD_TOKENS = 3;
    private static final double SAME_WORD_SECONDS = 0.3;

    private final TranscriptFiles files;
    private final long scope;
    private final CopyOnWriteArrayList<Heard> heard = new CopyOnWriteArrayList<>();

    // -= Constructors =-
    /**
     * Loads the outlines saved for this model and prompt.
     *
     * @param files the cache folder
     * @param scope identifies the model and prompt, so another model's transcripts never match
     */
    ExcerptIndex(TranscriptFiles files, long scope) {
        this.files = files;
        this.scope = scope;
        List<Heard> saved = new ArrayList<>();
        files.readFingerprints().forEach((key, bytes) -> {
            if (bytes.length > Long.BYTES && ByteBuffer.wrap(bytes).getLong() == scope) {
                byte[] levels = new byte[bytes.length - Long.BYTES];
                ByteBuffer.wrap(bytes).position(Long.BYTES).get(levels);
                AudioFingerprint.fromBytes(levels).ifPresent(audio ->
                        files.read(key).ifPresent(transcript -> saved.add(entry(audio, transcript))));
            }
        });
        heard.addAll(saved);
    }

    // -= Functions =-
    /**
     * Remembers a real transcription.
     *
     * @param key        its cache key
     * @param audio      its outline
     * @param transcript what the service returned
     */
    void add(String key, AudioFingerprint audio, Transcript transcript) {
        heard.add(entry(audio, transcript));
        byte[] levels = audio.bytes();
        files.writeFingerprint(key, ByteBuffer.allocate(Long.BYTES + levels.length).putLong(scope).put(levels).array());
    }

    /**
     * Builds an excerpt's transcript from what was heard before.
     *
     * @param excerpt outline of the new audio
     * @return the transcript, or empty if any part hasn't been heard before
     */
    Optional<Transcript> find(AudioFingerprint excerpt) {
        long deadlineNs = System.nanoTime() + SEARCH_BUDGET_NS;
        List<Found> found = new ArrayList<>();
        // Newest first: an excerpt is most likely of something just watched
        for (Heard candidate : List.copyOf(heard).reversed()) {
            if (System.nanoTime() > deadlineNs) {
                break;
            }
            excerpt.matchIn(candidate.audio()).ifPresent(match -> found.add(new Found(candidate, match)));
            if (!found.isEmpty() && coversAll(found, excerpt.frames())) {
                log.info("Excerpt recognised in {} cached windows", found.size());
                return Optional.of(combine(found, excerpt.frames()));
            }
        }
        return Optional.empty();
    }

    private static boolean coversAll(List<Found> found, int frames) {
        int reached = EDGE_FRAMES;
        boolean extended = true;
        while (extended && reached < frames - EDGE_FRAMES) {
            extended = false;
            for (Found each : found) {
                if (each.match().from() <= reached && each.match().to() > reached) {
                    reached = each.match().to();
                    extended = true;
                }
            }
        }
        return reached >= frames - EDGE_FRAMES;
    }

    private static Transcript combine(List<Found> found, int frames) {
        double duration = (double) frames / AudioFingerprint.FRAMES_PER_SECOND;
        List<Placed> placed = new ArrayList<>();
        for (Found source : found) {
            double shift = (double) source.match().offset() / AudioFingerprint.FRAMES_PER_SECOND;
            List<Word> words = source.heard().speech().words();
            for (int i = 0; i < words.size(); i++) {
                Word word = words.get(i);
                double middle = (word.start() + word.end()) / 2 - shift;
                int frame = (int) Math.floor(middle * AudioFingerprint.FRAMES_PER_SECOND);
                if (source.covers(frame) && deepestAt(found, frame) == source) {
                    Word moved = new Word(word.word(), Math.max(0, word.start() - shift),
                            Math.min(duration, word.end() - shift));
                    placed.add(new Placed(moved, source.heard().punctuated().get(i), source));
                }
            }
        }
        placed.sort((a, b) -> Double.compare(a.word().start(), b.word().start()));
        List<Word> words = new ArrayList<>();
        List<String> text = new ArrayList<>();
        Placed previous = null;
        for (Placed next : placed) {
            if (previous != null && previous.source() != next.source() && saidOnce(previous.word(), next.word())) {
                continue;
            }
            words.add(next.word());
            text.add(next.display());
            previous = next;
        }
        List<Segment> segments = words.isEmpty() ? List.of()
                : List.of(new Segment(words.getFirst().start(), words.getLast().end(), String.join(" ", text), 0, 0));
        return new Transcript(duration, 0, segments, words);
    }

    private static Found deepestAt(List<Found> found, int frame) {
        Found deepest = null;
        for (Found each : found) {
            if (each.covers(frame) && (deepest == null || each.depth(frame) > deepest.depth(frame))) {
                deepest = each;
            }
        }
        return deepest;
    }

    // Two windows can time one word either side of their seam
    private static boolean saidOnce(Word first, Word second) {
        return normalise(first.word()).equals(normalise(second.word()))
                && Math.abs(first.start() - second.start()) < SAME_WORD_SECONDS;
    }

    // Punctuation is attached per word now, because an excerpt cuts through segments
    private static Heard entry(AudioFingerprint audio, Transcript transcript) {
        Transcript speech = SegmentFilter.keepSpeech(transcript);
        String text = String.join(" ", speech.segments().stream().map(Segment::text).toList());
        String[] tokens = text.strip().split("\\s+");
        List<String> punctuated = new ArrayList<>();
        int next = 0;
        for (Word word : speech.words()) {
            String display = word.word();
            for (int i = next; i < Math.min(tokens.length, next + LOOKAHEAD_TOKENS); i++) {
                if (normalise(tokens[i]).equals(normalise(word.word()))) {
                    display = tokens[i];
                    next = i + 1;
                    break;
                }
            }
            punctuated.add(display);
        }
        return new Heard(audio, speech, List.copyOf(punctuated));
    }

    private static String normalise(String text) {
        return text.replaceAll("[^\\p{L}\\p{N}]", "").toLowerCase(Locale.ROOT);
    }
}
