# COMP3011 Assignment 3 - Java Application and Demo

A video player that shows speech-to-text subtitles, and the local web service that produces them.

*This README was written with Claude.*

```
VideoPlayer (JavaFX)                                   SubtitleServer (Spring Boot, 127.0.0.1:8080)

 media file                                             POST /api/v1/subtitles
   |-- frame-decoder -> frame-worker x N -> screen        SubtitleController
   |                         ^                              -> SubtitleService
   |                         | SubtitleTimeline               -> TranscriptCache --- subtitle-cache/
   |                         | (immutable snapshot)             -> OpenAiTranscriptionClient -> OpenAI whisper-1
   '-- AudioWindowReader     |
         -> SubtitleScheduler                             GET /api/v1/global/usage
              -> HttpSubtitleClient --- WAV --->            UsageMeter
```

## Running

Both programs need Java 25 and Maven.

```bash
scripts/run-server.sh /path/to/key.txt        # leave running
scripts/run-player.sh -nS -a "/path/to/movie.mp4"
```

The scripts are in the repository, work on macOS and Linux and accept paths containing spaces. The key is read from the file in place and is never printed, logged or
copied. Without the script the server also accepts the `OPENAI_API_KEY` environment variable.

`S` or the CC button switches subtitles on and off. They start on only when `-S` or `--subtitle-frames` is given.

| Task | Command |
|---|---|
| Test the server offline | `cd SubtitleServer && mvn verify` |
| Test the player offline | `cd VideoPlayer && mvn verify` |
| Build the submission zips | `scripts/build-submission.sh <output folder>` |

## The service

`POST /api/v1/subtitles` takes a multipart part named `audio` holding a WAV file and returns

```json
{"durationSeconds": 14.0, "cached": false,
 "segments": [{"start": 1.2, "end": 3.4, "text": "Run! Run!"}],
 "words": [{"word": "Run", "start": 1.2, "end": 1.6}]}
```

Times count from the start of the upload, so a response depends only on the audio bytes. The player adds the window's
position in the media. Segments with `no_speech_prob > 0.6` and `avg_logprob < -1.0` are removed with their words.

`GET /api/v1/global/usage` returns `{"usage": s}`, the seconds OpenAI billed (`usage.seconds`) since the server
started. Cache hits and failed calls add nothing.

## How subtitles get on screen

1. `AudioWindowReader` reads the original audio ahead of playback in windows of about 12 s. Each cut moves to the
   quietest moment within 2 s of its grid line, and each upload carries 1 s of overlap on both sides. Times are the
   file's own timestamps, so files that start below or above zero, or do not state their length, keep correct timing.
2. `SubtitleScheduler` uploads the window under the playhead first, then the next two, two at a time. A seek only moves
   the playhead, so the new position gets the next free upload.
3. `WindowTranscript` keeps the words each window owns and `PunctuationAligner` restores their punctuation, which
   whisper-1 leaves off word timings.
4. `CueBuilder` and `LineBreaker` form cues of at most two lines and 7 s, aiming for 42 characters a line and at least
   1 s on screen. They start cues at pauses and sentence ends and break lines after punctuation where possible. A cue
   ends early when the next phrase is already being spoken.
5. `SubtitleRenderer` draws each cue once. Frame workers and the display share that image.

## Threads

| Thread | Owner | Work | Stops when |
|---|---|---|---|
| JavaFX application | JavaFX | clock, display, commands, status line | the application exits |
| `frame-decoder` | `FrameParallelEngine` executor | decodes in order | playback closes |
| `frame-worker` (cores - 1) | `FrameParallelEngine` pool | effects and conversion, at minimum priority | playback closes |
| `subtitle-scheduler` | `SubtitleScheduler` executor | all scheduling decisions and audio reading | the player shuts down |
| `subtitle-request` (2) | `SubtitleScheduler` pool | blocking HTTP uploads | the player shuts down |
| `media-watch` | `MediaRecovery` executor | polls for lost media | interrupted when the player shuts down |
| Tomcat virtual threads | Spring Boot | one per request | the request ends |
| logback async worker | Spring Boot logging | writes the console | the server stops |

The frame engine's own correctness argument is in the player's README, which is `VideoPlayer/README.md` in the
repository and `README.md` inside `VideoPlayer.zip`.

## Shared state, invariants and guards

| State | Invariant | Guard | Ordering evidence |
|---|---|---|---|
| window states, playhead, in-flight count | at most 2 uploads, and no finished window is uploaded again | confined to `subtitle-scheduler` | other threads only submit tasks, and submission happens-before execution |
| subtitle timeline | readers never see a half-built timeline | immutable object in a `volatile` field | the volatile write happens-before each read |
| subtitle switch | one writer, seen by the next frame processed | `volatile`, written only by the JavaFX thread | the same volatile rule |
| rendered cues | an image is never modified after rendering | `ConcurrentHashMap.computeIfAbsent` | map insertion happens-before retrieval |
| playback health | one message, chosen by priority | confined to the JavaFX thread | background reports arrive by `Platform.runLater` |
| media watch number | a cancelled watch never resumes playback | one writer and a `volatile` read | checked again on the JavaFX thread before resuming |
| transcript cache | at most one upstream call in flight per key | `putIfAbsent` admits one owner | waiters read the owner's `CompletableFuture` |
| cache files | an entry is whole or absent | temporary file then atomic move | one owner writes each key |
| usage | equals the sum of successful upstream calls | `AtomicLong` microseconds, `addAndGet` | atomic read-modify-write |
| upstream calls | at most 4 at once | fair `Semaphore` with a timed wait | released in `finally` |

## Why it is correct

**Safety.** Each mutable object above has one owning thread or one atomic operation that decides. No lock is held
during a network call, disk access for the cache or an audio decode. A failed transcription is removed from the cache
before its waiters wake, so a failure is never stored.

**Stale results.** A window's result is keyed by its position in one file, so it stays valid after a seek and is
simply kept. A different file gets a new scheduler. A closed scheduler rejects late results, so it cannot change the
timeline it published.

**Progress.** During playback the JavaFX thread and frame workers never wait for subtitles. They read whichever
timeline is current. HTTP requests have timeouts, the server starts no retry after its 25 s budget, and player retries
back off with jitter to at most 5 s (30 s when a request was refused). There is no circular wait, because the scheduler never waits on its request threads and request
threads only submit results back.

**Shutdown.** Each executor has an owner that shuts it down. Uploads, engine threads and the media watch are
interrupted, while the scheduler finishes the read it is doing. The engine and subtitle executors are each awaited for
up to 2 s, and a thread that outlives that is reported.

**Evidence.** Tests run real threads and real HTTP. They cover 200 simultaneous requests, 200 identical requests
billed once, callers racing on one key, outage and recovery, a file that disappears and returns, the engine's frame
accuracy against the single-threaded original and one subtitle effect shared by 8 threads. A passing test is evidence
about the schedules it ran, and the arguments above cover the others.

## Failures

| What fails | The user sees | What happens | Recovery |
|---|---|---|---|
| Internet or OpenAI | `Subtitles offline: retrying`, or `Subtitle service not responding: retrying` if this position already has subtitles | playback continues and cached subtitles still show | automatic |
| Subtitle server | the same messages | playback continues | automatic when it returns |
| API key refused | `Subtitles unavailable: request refused, check the server's API key` | a retry every 30 s | restart the server with a valid key, then automatic |
| OpenAI or the server cannot process the sound | `Subtitles unavailable: the subtitle service could not process the sound, retrying` | a retry every 30 s | automatic if it starts working |
| Media removed | `Media unavailable: waiting for the drive, playback will resume by itself` | the last frame stays up | resumes at the same position, paused if it was paused |
| The file cannot be read for subtitles | `Media unreadable: check the drive` | a retry every second | automatic once it is readable |
| The file's sound cannot be decoded | `Subtitles unavailable: this video's sound could not be read` | a retry every second | automatic once it can be decoded |
| No audio track | `No subtitles: this video has no audio` | video plays | none needed |
| No output for the sound format | the file name with `(sound unavailable)` | video and subtitles play | none needed |
| Console not being read | nothing | log lines are dropped | requests never wait for logging |

The server keeps failure classes apart. It answers 503 with `Retry-After` for try later, 502 for a key refused by
OpenAI, 422 for audio OpenAI refused and other 4xx codes for a bad upload. Only 502 blames the key.

## Design decisions and trade-offs

**Where subtitles are drawn.** `-S` is a frame processor, so `-SbS` ages one copy of the subtitles under a crisp one.
Workers run about 0.85 s ahead of the screen, so subtitles drawn mid-stack switch on and off that much later. Instances at
the end of the stack, or subtitles switched on without `-S`, are drawn at display time from the same image and switch
instantly. Always drawing at display time would lose effect compositing, and always drawing in workers would lose
instant switching. The frame number never overlaps the subtitles, so `-S` followed only by `-n` counts as the end of
the stack and `-Sn` switches instantly too.

**A separate audio reader.** Reusing the playback decoder's audio would make every first-viewing subtitle late by a
window plus the service's 1 to 3 s. Reading ahead costs a second decoder and keeps subtitles on time,
apart from a few seconds at the start or after seeking to a part not yet transcribed.

**Windows and overlap.** Whole phrases transcribe far better than fragments. The overlap costs roughly a fifth more
billed audio (163 s for a 137 s trailer) and makes lost or invented words at the edges less likely.

**Repeatable audio bytes.** The cache key is a SHA-256 of the audio, model and prompt. A decoder reused after a seek
and FFmpeg's resampler both gave history-dependent bytes, so each read uses a fresh decoder and the player's own
deterministic resampler. A renamed file, or any client sending the same bytes, therefore hits the cache.

**Excerpts.** A trimmed or re-encoded excerpt has different bytes, so on a miss the server compares a loudness outline
of the upload with those it has transcribed. It answers from the cache only if every second matches and nothing is
left uncovered, because wrong subtitles would be worse than paying again. The search is limited to 0.5 s.

**HTTP/1.1 to OpenAI.** In testing, HTTP/2 reused a connection that died with the network and never recovered.
HTTP/1.1 abandons it after a timeout and reconnects.

**Cache location.** Entries live in `subtitle-cache` and survive restarts. The folder is in the server's working
directory, or at the repository root when the script is used, and `--subtitles.cache-dir` moves it. Entries are not
evicted, which is reasonable at a few kilobytes per window.

## Privacy and security

- New audio is uploaded only while subtitles are switched on.
- The cache holds text, timings and a loudness outline that cannot be played back, never audio or the key.
- The key exists only in the server's memory and the `Authorization` header. Provider messages that echo part of a key
  are discarded.
- A malformed key stops the server at start-up without being shown. Key files saved by Windows editors still work.
- The server listens only on the loopback interface, so other machines on the network cannot spend the key.

## Known limits

- An excerpt is recognised only if all of it was transcribed before by this server at the same speed. Anything less is
  transcribed again, as are excerpts of entries saved before excerpt matching existed.
- whisper-1 can mishear words, invent text over music and start a first word up to about half a second early.
- A file that moves to a different path, such as a drive remounted under another name, must be reopened by hand.
- Japanese and Chinese wrap between characters. Right-to-left scripts render but their line breaking is basic.

## Sources

- Subtitle guidelines follow the brief, which simplifies the Netflix Timed Text Style Guide and the DCMP Captioning Key.
- The WAV container approach and the order of line-length fallbacks follow S. Ratcliffe's advice on the course forum.
- The player extends the Assignment 2 player built on S. Ratcliffe's starter code. The server adapts Thai Le's
  Assignment 1 service.
