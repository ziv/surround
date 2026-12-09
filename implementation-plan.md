# Implementation Plan: Measurement Infrastructure and Band Probe

Dec 9, 2026 · Ziv Perry and Claude (Anthropic) · [CC BY-SA 4.0](https://creativecommons.org/licenses/by-sa/4.0/)

This plan turns software work items 1–6 of the [research plan](research-plan.md) into six milestones, each with a check that proves it works. Together they deliver Gate G0 and every tool that Phase 1 needs. The detector, the floor tracker, the haptics and the aid itself (work items 7–11) are planned after Gate G1, because the chosen band and signal decide their design.

## Starting point

The Android project exists in `android/` and holds no research code yet.

| Property | Value |
| --- | --- |
| Template | Empty Activity, Jetpack Compose, one module `:app` |
| Package and application ID | `com.zivperry.surround` |
| SDK levels | minimum 35 (Android 15), compile and target 37 |
| Build | Gradle 9.6.0, Android Gradle plugin 9.5.3, Kotlin 2.2.10, Kotlin DSL |
| Verified | The debug build and the template's unit test pass from the command line |
| Prototype to port | `prechecks/public/fft.js`, `core.js` and `cane-detect.js` |

Minimum SDK 35 matches the Galaxy S21 under test. Phones borrowed for E1.7 and E4.7 must run Android 15 or later, or the minimum is lowered then.

## Decisions

Each decision below is the default this plan builds on. The ones marked "verify" depend on how the phone behaves and are tested in the milestone named.

| Topic | Decision | Reason |
| --- | --- | --- |
| Modules | `:app` (Android), `:core` (pure Kotlin on the JVM), `:cli` (command-line tool) | The research plan requires one processing core that runs on the phone and on the computer |
| Audio API | `AudioTrack` and `AudioRecord` in Kotlin, behind one `AudioEngine` interface | Full control of source, rate, device and effects without native code. AAudio through the NDK is the fallback if dropouts cannot be removed (verify in M2) |
| Playback mode | A static, looped `AudioTrack` buffer for periodic signals | The system repeats the buffer itself, so the ping period is exact to the sample and the app cannot cause an underrun. Streaming mode is the fallback for long one-shot signals (verify in M2) |
| Time reference | The direct loudspeaker-to-microphone path, as in the prototype | Range is measured from the direct arrival inside the same recording, so the unknown start offset between playback and capture does not matter |
| Sample format | 32-bit float capture where the phone grants it, 16-bit otherwise; stored as captured | No level is lost and nothing is converted before storage |
| Recording format | One folder per recording: two WAV files, three CSV files, one JSON | Open formats that any tool reads, which the public data set needs |
| Transfer | The command-line tool pulls recordings over USB with `adb`; the app can also share a recording as a zip | USB is fastest at the desk; sharing works outdoors without a computer |
| User interface | Jetpack Compose, English, portrait only | Matches the documents and the open-source audience. Portrait lock keeps the loudspeaker channels fixed |
| Plots | The command-line tool writes CSV tables and SVG plots with its own small plot writer | No plotting dependency, and the same command gives the same picture on any computer |
| Raw data | Recordings live in `data/`, outside git; the regression manifest is tracked | A 60-second recording is about 12 MB. Publication of the data set is decided with the paper |
| Rust | Not used in these milestones | Nothing here approaches the ping period in processing time. The boundary for a later move is defined below |

One change from the order in the research plan: the offline toolbox (item 5) is built before the band probe (item 4). Gate G0 needs the toolbox, and the band probe's analysis runs in it.

## Architecture

The app records and the core computes. Nothing in `:core` imports an Android class, and nothing in `:app` implements signal processing.

```
android/
  app/     Android app: audio engine, sensors, storage, screens
  core/    signals, FFT, matched filter, echo profile, recording format, analyses
  cli/     command-line tool: pull, inspect, analyse, plot, regress
data/      recordings and reports (not in git), regression manifest (in git)
```

| Module | Holds | Depends on |
| --- | --- | --- |
| `:core` | Signal generators, FFT, matched filter, aligned echo profile, the prototype's range estimator, recording reader and writer, Phase 1 analyses | Kotlin standard library only |
| `:app` | `AudioEngine`, motion capture, the recorder, band-probe and trial screens, export | `:core`, Android SDK, Compose |
| `:cli` | Commands, tables, SVG plots, `adb` wrapper | `:core` |

The interfaces that matter are small:

```kotlin
// :core
data class SignalSpec(kind, f0Hz, f1Hz, durationS, periodSamples, amplitudeDbfs, repeats)
fun render(spec: SignalSpec, sampleRate: Int): FloatArray          // the exact samples to play
class EchoProfiler(spec, sampleRate) { fun push(period: FloatArray): EchoProfile? }
class Recording(dir) { val meta; val rx; val tx; val motion }      // reads and writes the folder

// :app
interface AudioEngine {
    fun start(request: AudioRequest, onBlock: (FloatArray) -> Unit): AudioGrant   // what the phone really gave
    fun stop(): IntegrityReport
}
```

The Rust boundary, if it is ever needed, is `EchoProfiler` and the detectors behind it: arrays of samples in, arrays of numbers out, no objects crossing.

### Audio engine

The engine's job is to play exactly the samples it was given, capture exactly what the microphone produced, and prove that no sample was lost.

- **Request and grant.** Every setting is requested explicitly: sample rate, audio source, encoding, channel layout, output device and channel. What the phone actually granted is read back and stored, because Android may silently substitute.
- **Sources.** Capture can use the unprocessed, voice-recognition, camcorder, microphone and default sources. The platform echo canceller, noise suppressor and gain control are switched off for the session, and their reported state is stored.
- **Loudspeaker choice.** The output device is chosen with a preferred device; the top or bottom loudspeaker is then the left or right channel of a stereo buffer. Which channel is which is found by test and stored per phone model. On the Galaxy S21 in portrait the right channel is the bottom loudspeaker.
- **Level.** The media volume is set to a fixed index by the app, and the level is varied through the sample amplitude in dBFS. Both are stored.
- **Capture thread.** One dedicated thread at audio priority reads fixed blocks into preallocated buffers and allocates nothing while recording.
- **Integrity.** Five measures are kept: playback underruns reported by the system, clipped input samples, blocks dropped because processing was slow, blocks the system silenced, and shifts of the direct path. The direct arrival must sit at the same sample index in every ping period, so a single lost or inserted sample in either direction shows as a shift. A recording with any shift, dropped block or silenced block is marked void.
- **Clock.** Audio frame positions are tied to the boot-time clock through the system's audio timestamps, and motion samples carry timestamps on the same clock (verified in M3 with a vibration pulse that both the microphone and the accelerometer register).

### Processing core

The core starts as a direct port of the prototype, so the first native results can be compared with the browser results.

| Prototype | Core | Change |
| --- | --- | --- |
| `fft.js` | `Fft` | None |
| `core.js`: `makeChirp` | `Signals` | Adds exponential sine sweep, tone and silence; band, duration and period become parameters |
| `core.js`: `matchedFilter`, `alignedProfile` | `EchoProfiler` | Same mathematics: circular matched filter over one period, aligned to the direct path and divided by it |
| `cane-detect.js` | `PrototypeRange` | Ported unchanged and frozen. It is the reference for Gate G0, not the research detector |

The research plan asks that phone and computer give identical output. Addition, multiplication and square root are exact on both, but sine, cosine and logarithm may differ in the last bit between the Android runtime and a desktop JVM. The target is bit-identical output, using the strict mathematics functions; the pass criterion is distances equal within 0.1 mm and levels within 0.01 dB (verify in M4).

## Recording format

A recording is a folder named by its start time and experiment, for example `2026-12-14T10-32-05Z_E1.2`.

| File | Content |
| --- | --- |
| `rx.wav` | Raw microphone samples for the whole recording: one channel, at the granted rate and encoding (float or 16-bit) |
| `tx.wav` | The exact samples given to the loudspeaker, in stereo: one loop for a looped signal, the whole buffer for a one-shot signal |
| `motion.csv` | One row per sensor event: boot-time timestamp in nanoseconds, sensor name, values. Accelerometer, gyroscope and game rotation vector at the highest rate the phone gives. The header is `t_ns,sensor,x,y,z,w` |
| `pings.csv` | The phone's own range analysis, one row per ping period after the warm-up: the level of the direct path, the distance and level of the nearest obstacle (empty when none was found), and the noise level. The header is `period,direct_db,distance_m,level_db,noise_db` |
| `profile.csv` | The phone's own mean echo profile over the same pings: echo level against range, one row per profile sample. The header is `range_m,level_db` |
| `meta.json` | Everything else, described below |

`pings.csv` and `profile.csv` exist only for a signal that has a matched filter, which a chirp and a sweep have and a tone and silence do not. Their numbers are written in full, so the values read back are exactly the values the phone computed.

`meta.json` carries a schema version, the recording's name, its start time and length, and these groups:

- **Experiment.** Experiment ID, site, target, true distance and how it was measured, tilt, grip, temperature, development or held-out set, whether the recording is marked as walking or outdoor, free-text note.
- **Signal.** Kind, band, duration, window, period in samples, amplitude, number of repeats.
- **Output.** Requested and granted sample rate, device, channel, playback mode, media volume index.
- **Input.** Audio source, requested and granted rate, encoding, channel layout, the active microphones as the phone reports them, and the state of the three platform effects.
- **Device and app.** Maker, model, Android version, app version and git commit. A commit marked `-dirty` means the app was built with uncommitted changes.
- **Integrity.** Frames recorded and captured, the number of warm-up frames, ping periods and profiles, direct-path shifts and drift, direct-path level and its range, input peak, clipped samples, dropped blocks, silenced blocks, underruns, the media volume at the start and its range, the void flag with its reasons, and warnings.
- **Timing.** Pairs of audio frame position and boot-time clock for capture and for playback, about one pair a second, and the boot-time clock of scripted events such as the vibration pulse of the clock check.
- **Privacy filter.** Whether the 6 kHz high-pass was applied before storage, and its cutoff and length. The recorder applies it to every recording marked as walking or outdoor, as the research plan requires.
- **Motion.** Per sensor: the part's name, the number of events, the measured rate and the largest gap; and how long events took to arrive.
- **Range.** The summary of `pings.csv`: the estimator's name, the number of pings analysed and how many gave a distance, the median distance with its 5th and 95th percentile, the median echo level and the median noise level.

The schema version is 2. Schema 1, written by milestone M3, has no `pings.csv`, no `profile.csv` and no range group; every tool still reads it.

Four rules complete the format:

- **Ground truth first.** Ground truth is entered in the metadata form before the recording starts, and the form cannot be edited after the first ping.
- **Void.** A recording is void, and no analysis may use it, if any of these happened: the microphone delivered no audio; capture or writing failed; the direct path shifted, or drifted by 1.5 samples or more; a block was dropped or silenced; playback underran; the media volume changed; the granted sample rate differs from the requested one; or the file holds fewer frames than were captured. Clipped samples and an early stop are stored as warnings.
- **Warm-up.** The first 12 ping periods are stored like the rest. The integrity group gives their length in frames, and analyses skip them.
- **Unfinished recordings.** While a recording is being written its folder name ends in `.partial`. The suffix goes when `meta.json` is complete, so a folder without the suffix is whole.

The privacy filter is a linear-phase high-pass of 255 coefficients with a Kaiser window. It removes everything below 5.5 kHz by at least 78 dB and changes nothing above 6.5 kHz. Its delay is removed before storage, so a sample keeps its position and echo ranges are unaffected.

On the phone the recordings are in the app's own folder on shared storage, `/sdcard/Android/data/com.zivperry.surround/files/recordings/`. On the computer they are in `data/recordings/`.

## Milestones

Each milestone ends with a check on the computer that runs by one command, and a check on the phone. With the phone connected over USB, installing, launching, reading logs and pulling recordings are scripted; placing the phone and measuring the true distance are manual.

| Milestone | Delivers | Research plan item | Done when |
| --- | --- | --- | --- |
| M1 | Three modules and the ported core | 1 | Core tests pass on the computer; the app still builds and starts |
| M2 | Audio engine and a diagnostic screen | 2 | 60 seconds of pings on the phone with zero underruns and zero direct-path shifts |
| M3 | Recorder: signal, metadata, motion, storage, export | 3 | A 60-second recording reaches the computer intact and passes `inspect` |
| M4 | Offline toolbox and regression set | 5 | Gate G0: the wall calibration is reproduced within 2 cm, and phone and computer agree |
| M5 | Band probe and trial screens | 4 | E1.0–E1.6 can each be run and analysed; one report per phone |
| M6 | Signal options | 6 | Chirp pairs, ramps and randomised timing pass their synthetic tests and one recording each |

### M1: Skeleton and core

- Add `:core` and `:cli` to the Gradle build, with `:app` depending on `:core`.
- Port `Fft`, `Signals`, `EchoProfiler` and `PrototypeRange`.
- **Tests on the computer.** FFT against a direct transform; a chirp's matched-filter peak has the expected width for its bandwidth; a synthetic recording with a direct path and an echo at a known delay returns that range within 2 mm; the profile at index 0 is exactly 1.
- **Check.** `./gradlew check` passes and `./gradlew :cli:run --args="selftest"` prints a pass table.

### M2: Audio engine

- Implement `AudioEngine` with request, grant and the three integrity counters.
- Add a diagnostic screen: start and stop, granted settings, live direct-path level, input peak, the counters.
- **Checks on the phone.** The 10–18 kHz prototype chirp runs for 60 seconds with zero underruns and zero shifts. The same run repeats with the screen dimmed and with another app playing sound, to learn what breaks it. The loudspeaker channels are identified by covering each loudspeaker in turn.
- **Decisions closed here.** Static loop or streaming; whether AAudio is needed; whether float capture is granted; which audio source the diagnostic screen defaults to.

#### Outcome on the Galaxy S21

Milestone M2 was checked on 8 December 2026 on a Samsung Galaxy S21 (SM-G991B, Android 15), at rest and connected by USB, with the media volume at index 10 of 15. Every run was started from the computer and read from the log. Levels of the direct path are relative to the signal sent.

| Check | Result |
| --- | --- |
| 60 seconds, static loop (three runs) | Clean. 703 profiles each, no shift, no underrun, no dropped block, no clipped sample |
| 60 seconds, streaming (two runs) | Clean, the same counts |
| Low-latency playback, 20 seconds, static loop and streaming | Clean. The direct path is 4 dB lower than in normal playback: −39.0 against −34.9 dB, alternated twice |
| Position of the direct path within a run | Constant to ±0.02 sample while nothing near the phone moves. Steps of up to 0.6 sample come together with a level change and show no trend, so playback and capture share one clock. Both rates measure 48 000.0 ± 0.2 Hz from the system's audio timestamps |
| Start of playback | The first second is up to 2 dB low and half a sample off. The diagnostic leaves the first 12 pings out of its level and drift statistics |
| Loudspeaker channels | Right −35.1 dB, left −63.5 dB, both −35.0 dB. The right channel is 28 dB stronger at the microphone, which agrees with the prototype's use of the right channel for the bottom loudspeaker. Not yet confirmed by covering a loudspeaker |
| Capture sources, direct-path level and input peak | Unprocessed −35.2 dB and −34 dBFS; voice recognition −8.9 and −8.0; camcorder −4.6 and −3.3; microphone −5.0 and −3.4; default −5.3 and −3.9 |
| Float capture | Granted for every source. 16-bit capture gives the same level and the same noise |
| Platform effects | Echo canceller and noise suppressor exist and report off. Automatic gain control does not exist as a controllable effect |
| Declared capabilities | Unprocessed source: declared unsupported, yet granted and 26 dB below voice recognition. Near-ultrasound microphone and loudspeaker: declared supported. Native output 48 000 Hz, 192 frames per buffer |
| Media volume | Index 5: −46.3 dB. Index 10: −35.4 dB. Index 15: −27.2 dB, input peak −25 dBFS, no clipping |
| Volume keys pressed during a run | Two presses change the level by 2.5 dB. No sample is lost, so the integrity counters do not notice |
| Screen switched off during a run (two runs) | About five seconds later Android replaces the microphone signal with zeros. The stream keeps running. The engine counts the silenced blocks and the run is marked not clean |
| Another app playing sound | Not tested. The phone's ring and notification sounds were muted, so nothing could be triggered from the computer |
| Emulator | Runs, and is correctly marked not clean: it has no acoustic path from loudspeaker to microphone. It is of no use for audio checks |

Decisions closed:

- **Playback mode.** The static loop stays the default for periodic signals. Streaming is verified too, and serves signals that do not fit one loop.
- **AAudio.** Not needed. `AudioTrack` and `AudioRecord` lose no sample in either mode.
- **Capture format.** Float, which the phone grants.
- **Default source.** Unprocessed. It leaves 34 dB of headroom at volume index 10 and 25 dB at the maximum. The other four sources add 26 to 30 dB of gain, which leaves 3 to 8 dB at index 10 and none at the maximum.
- **Integrity measures.** The engine keeps five, not three: underruns, clipped samples, blocks dropped by slow processing, blocks silenced by the system, and shifts of the direct path with its sub-sample drift.

Carried to later milestones:

- **M3.** The recorder stores the media volume at the start and at the end, and marks a recording void if it changed. It marks the first second as warm-up. It keeps the screen on. A foreground service of the microphone type is needed before any session in which the screen may turn off.
- **M5.** Normal and low-latency playback differ by 4 dB, so one of the two paths processes the signal; E1.1 compares their responses, and normal playback stays the default until then. The phone names one active microphone without a position, and none for the camcorder source, so E1.0 must identify the microphones by experiment. Whether the gain of the four processed sources varies with level is part of E1.4.
- **Manual checks still open.** Cover each loudspeaker in turn; play sound from another app during a run.

A scripted run needs no touch on the phone. Its result is one line in the log, tagged `Surround` and starting with `diag done`:

```bash
adb shell am start -S -n com.zivperry.surround/.MainActivity --es run diag --ei seconds 60
```

Optional extras are `channel` (left, right, both), `source` (unprocessed, voice, camcorder, mic, default), `playback` (static, stream), `lowLatency`, `float` and `volume`.

### M3: Recorder

- Signal form (kind, band, duration, period, amplitude, loudspeaker, source, rate), metadata form with ground truth, motion capture, the recording writer, a list of recordings, share as zip.
- `surround pull` copies new recordings to `data/recordings/` and verifies sizes; `surround inspect` prints the metadata, the integrity counters and a per-period table of the direct-path index.
- **Checks.** A 60-second recording reaches the computer intact and is not void. The tap test shows the offset between the audio clock and the sensor clock. The privacy filter leaves no energy below 5.5 kHz in a recording marked as walking or outdoor.

#### Outcome

Milestone M3 was built and checked on 9 December 2026: first on the computer and the emulator, then on the Samsung Galaxy S21 (SM-G991B, Android 15), at rest and connected by USB, with the media volume at index 10 of 15. Every recording on the phone was started from the computer. All three checks pass.

| Check | Result |
| --- | --- |
| Tests of the core on the computer | Pass, 45 tests. The new ones cover the WAV files (float and 16-bit, and a file that was never closed), the metadata, the privacy filter, the integrity tracker, a whole recording folder written and inspected, and the clock check on a synthetic tap |
| Privacy filter, computed response | At least 78 dB down from 0 to 5.5 kHz; within 0.01 dB of unity from 6.5 kHz up. A 12 kHz tone comes out at the same sample positions it went in |
| Lost samples, synthetic | Five samples cut out of a synthetic recording give exactly one shift, in the period where they were cut |
| Scripted recording on the emulator | The four files are written, the folder loses its `.partial` suffix, and the recording is correctly void: the emulator has no acoustic path |
| `pull` from the emulator | The recording arrives with every file at the size it has on the device. A second `pull` copies nothing. `adb` can read the app's folder on the emulator, which runs Android 17 |
| `inspect` on the pulled recording | Prints the metadata and both sets of integrity measures. The frame counts agree with the files |
| Privacy filter on the emulator | The emulator's microphone noise is almost all below 5.5 kHz. In a recording marked as walking or outdoor, the stored file holds 90 dB less power below 5.5 kHz than in total, and as many frames as were captured |
| Record and stop by hand, share as zip | Work on the emulator. A recording stopped early carries the warning that it is shorter than planned |
| 60-second recording on the Galaxy S21 | Good, not void: 2 883 584 frames, 702 profiles, no shift, no dropped or silenced block, no underrun, no clipped sample, volume unchanged. The direct path stays at sample 3187 and drifts by 0.33 sample at most |
| `pull` from the Galaxy S21 | The recording arrives whole: 15.9 MB in four files, every size equal to the phone's. `adb` reads the app's folder on Android 15 directly |
| `inspect` on that recording | Ends with status 0. The measures counted again from `rx.wav` equal the phone's: 0 shifts, the same drift, the same direct-path level of −35.69 dB |
| Direct-path level within the minute | Falls slowly, from −35.26 dB after two seconds to −35.69 dB at the end. A level measurement must therefore say when in the recording it was taken |
| Audio timestamps | 60 pairs for capture and 60 for playback. Capture and playback both measure 48 000.0 Hz, and no capture pair lies more than 0.06 ms from a constant rate |
| Motion sensors | Accelerometer and gyroscope (LSM6DSO) at 500 Hz, largest gap 4.5 ms. Game rotation vector at 100 Hz, largest gap 12.5 ms. Events reach the app 0.8 to 41 ms after their own timestamp. Motion starts 0.27 s before the first audio frame and ends 0.16 s after the last |
| Clock check on the Galaxy S21, eight recordings | The accelerometer registers the vibration pulse 4.8 ms after the microphone on average, between 1.5 and 8.9 ms. The pulse stands 15 to 17 dB above the background in the microphone signal and 42 to 44 dB in the accelerometer, with the chirp playing or without it. The microphone registers the pulse 16 to 48 ms after the command |
| Privacy filter on the Galaxy S21, 20 seconds | The phone lay still; the recording was only marked as walking or outdoor, which switches the filter on. Good, not void. Below 5.5 kHz the stored file holds 129 dB less power than in total; the 60-second recording without the filter holds 20 dB less. The direct path keeps its level, −36.17 dB, and the measures counted from the filtered file agree with those the phone counted before the filter: no shift, and the same drift to 0.001 sample |

Decisions taken while building:

- **One channel.** The recorder stores one microphone channel. Two-microphone capture waits for E1.0, which finds out which microphones the phone has.
- **Clock check by vibration.** The clock check uses one 60 ms pulse of the phone's own vibration motor, three seconds into a recording, in place of a tap by hand. The pulse is repeatable, needs no hand on the phone, and its command time is stored. A tap by hand is analysed by the same command.
- **The app and the tool count separately.** The phone counts the integrity measures while it records, on the samples before the privacy filter. `inspect` counts them again from the stored file and reports any difference.
- **One user of the microphone.** The diagnostic and the recorder cannot run at the same time; the second one to start is refused.
- **No JSON library.** The core reads and writes `meta.json` with its own small reader and writer, so `:core` still depends on the Kotlin standard library only.
- **Nothing is overwritten.** `pull` copies a recording under a temporary name, compares every file's size with the phone's, and only then gives the folder its name. A recording that is already on the computer is never replaced; if it differs from the phone's copy, `pull` says so and stops there.

What the checks leave open:

- **Clock offset.** Audio and motion share the boot-time clock. The 5 ms by which the accelerometer trails the microphone is about two of its samples and is not corrected. The check finds the start of the pulse to about 2 ms in each signal, so the spread of ±4 ms is partly its own.
- **Privacy filter with speech and in motion.** The filter was checked with the phone at rest, where room noise was the only sound below 5.5 kHz. Speech next to the phone and a recording made while walking have not been tried.
- **Foreground service.** It is still to be built before a session with the screen off. Until then the app keeps the screen on while it records.
- **Do Not Disturb.** It was off during these checks. The recordings for the paper need it on.
- **Uncommitted build.** The check recordings carry a commit marked `-dirty`, because the app was built before M3 was committed. They prove the pipeline and are not data for the paper.

A scripted recording needs no touch on the phone. Its result is one line in the log, tagged `Surround` and starting with `rec done`:

```bash
adb shell am start -S -n com.zivperry.surround/.MainActivity --es run record --ei seconds 60 --es experiment M3
```

It takes the extras of the diagnostic run, and `experiment`, `note`, `target`, `distance` (true distance in metres), `walking` (true applies the privacy filter), `signal` (chirp or silence) and `vibrateAtMs` (the vibration pulse of the clock check).

The command-line tool is built once and then run from its folder:

```bash
cd android
./gradlew :cli:installDist
cli/build/install/surround/bin/surround pull
cli/build/install/surround/bin/surround inspect latest
cli/build/install/surround/bin/surround tap latest
```

- **`pull`** copies the recordings that are not yet on the computer and prints one line for each, with its verdict.
- **`inspect`** takes a folder, a name, a part of a name, or `latest`. It ends with status 0 only for a recording that is sound and not void.
- **`tap`** prints when the microphone and the accelerometer registered the same event, and the time between the two.

### M4: Offline toolbox and Gate G0

- Commands: `profile` (echo level against range, table and plot), `range` (distance against ground truth for a list of recordings), `regress` (pass/fail table over the regression manifest).
- The app stores the profile and the range it computed itself in the recording; `range` recomputes them on the computer and reports the difference.
- **Gate G0.** The wall is recorded again at the distances of the browser calibration, 0.1–0.9 m, with the same signal. The errors are within 2 cm, and the phone and the computer give the same distances.
- The G0 recordings become the first entries of the regression set.

#### Outcome so far

The toolbox and the app's own range analysis were built and checked on 9 December 2026, on the computer, on the emulator and with one check recording on the phone. Gate G0 itself is still open: it needs the wall recorded with the app on the Galaxy S21, which is a measurement by hand. The procedure is given below.

| Check | Result |
| --- | --- |
| Tests of the core on the computer | Pass, 56 tests. The eleven new ones cover simulated walls from 0.2 to 0.9 m, ranged within 2 mm; open space, which gives no distance; the stored analysis against the recomputed one; the two new files; and `inspect` noticing an analysis that is missing or was altered |
| Simulated walls at the seven calibration distances | `range --within 0.02` passes: the largest error is 0.2 mm, and the stored analysis equals the recomputed one to the last bit in all seven. This shows that the tool works, not that the phone does |
| `regress` on simulated recordings, in a scratch copy of the workspace | Nine entries pass. A recording that is missing, an `rx.wav` that was changed, a result that moved by 1 mm and an error above the allowed one are each reported, and the status is then 1 |
| Privacy filter and the range analysis, simulated | The phone analyses the samples before the filter and the computer after it. The distance differs by 0.00002 mm, the echo level by 0.000002 dB and the noise level by 0.05 dB |
| Scripted recording on the emulator | Six files are written. The recording is correctly void, because the emulator has no acoustic path. `inspect` compares the two analyses all the same: the one made by the Android runtime equals the one made on the computer to the last bit, in 82 pings and in the mean profile |
| Scripted check recording on the Galaxy S21, 5 seconds, the phone at rest | A good recording with all six files. The analysis the phone stored equals the computer's to the last bit, in 47 pings and in the mean profile. No ground truth was given, so this says nothing about accuracy |
| The M3 recordings, which are of schema 1 | `inspect` still ends with status 0. `profile` and `range` analyse them and say that the phone stored no analysis of its own. With the phone lying on the desk the profile shows the phone's own echoes up to 0.5 m and one echo at 0.90 m. That echo is 12.7 dB below what a wall returns, next to the estimator's limit of 12 dB, so one recording reports it and another does not |
| Browser calibration read again (`browser-cal`) | The frozen estimator finds the wall in all seven perpendicular measurements, within 1.3 cm of the expected range. The table follows |

The browser calibration of 7 December 2026 is what Gate G0 has to reproduce. Each of its reports holds the echo profiles of its 16 pings, so the frozen estimator can be run over them. The true distance was measured along the phone's axis; the expected range is that distance times the cosine of the angle to the wall's normal, because the phone hears the shortest way to the wall.

| True, along the axis | Angle | Expected | Calibration page | Frozen estimator | Its error |
| --- | --- | --- | --- | --- | --- |
| 0.10 m | 2° | 0.100 m | 0.838 m | 0.101 m | +0.1 cm |
| 0.20 m | 5° | 0.199 m | 0.852 m | 0.210 m | +1.1 cm |
| 0.30 m | 7° | 0.298 m | 0.304 m | 0.304 m | +0.7 cm |
| 0.40 m | 7° | 0.397 m | 0.397 m | 0.397 m | −0.1 cm |
| 0.50 m | 5° | 0.498 m | 0.502 m | 0.503 m | +0.5 cm |
| 0.70 m | 4° | 0.698 m | 0.690 m | 0.690 m | −0.8 cm |
| 0.90 m | 5° | 0.896 m | 0.882 m | 0.883 m | −1.3 cm |
| 0.80 m | 34° | 0.661 m | 0.612 m | 0.612 m | −4.8 cm |
| 0.60 m | 31° | 0.513 m | 0.496 m | 0.435 m | −7.9 cm |
| 0.40 m | 36° | 0.325 m | 0.342 m | 0.342 m | +1.7 cm |

- **The calibration page was blind inside 0.25 m.** At 0.10 and 0.20 m it reported a farther echo. The frozen estimator was written afterwards, with the phone's own echoes taken from these same measurements, and finds the wall at both distances. Its seven perpendicular results are therefore not an independent test; Gate G0, with new recordings, is.
- **Against the tape distance** the largest perpendicular error is 1.7 cm, at 0.90 m. The research proposal quotes 1.6 cm for it and should be brought into line.
- **The three tilted measurements** are not part of Gate G0. Their expected range rests on the angle from the orientation sensor, and one of them is off by 7.9 cm.

Decisions taken while building:

- **A recording's distance is a median.** The estimator gives one distance per ping. The distance of a recording is the median over the pings after the warm-up, with the 5th and 95th percentile as its spread. If half of the pings or fewer gave a distance, the recording gives none.
- **One analysis, run twice.** The same class of the core runs in the app while it records and in the tool over the stored samples. `range` and `inspect` compare the two, ping by ping and in the mean profile. The tolerances are 0.1 mm and 0.01 dB; so far every comparison was equal to the last bit.
- **Void recordings are left out.** `profile`, `range` and `regress` skip a void recording and say so. `inspect` still compares the two analyses of a void recording, which is how the emulator check works.
- **The gate is a command.** `range --within 0.02` ends with status 0 only if every recording has a ground truth, gives a distance within 2 cm of it, and carries an analysis by the phone that agrees with the computer's. A void recording is named and does not count either way.
- **The regression set is a manifest.** `data/regression.json` lists each recording by name with the SHA-256 of its `rx.wav`, its ground truth and tolerance, and the result it gave when it was listed. `regress` checks two things for each entry: the result is within the tolerance of the truth, and it has not moved by more than 0.1 mm since it was listed. The recordings themselves stay outside git, so an entry whose recording is not on the computer is reported as missing.
- **Simulated recordings are kept apart.** `simulate` writes a synthetic recording with a known answer, for trying the tools without a phone. Its device model is "simulation". It cannot be written into `data/recordings/` or listed in the regression set, and `range` labels it.
- **Plots.** Several recordings are drawn as stacked panels over one range axis, each with its true distance and its estimate. Every plot has its table beside it as CSV. The two colours are checked for colour-blind readers, and each file carries a dark variant.

What is open:

- **Gate G0 on the Galaxy S21.** The wall within 2 cm has not been shown on the phone yet. The phone's distances equal to the computer's has been shown on one check recording, and the gate checks it again on each wall recording.
- **A wall that stands still at 0.10 m.** Inside 0.35 m the frozen estimator follows the phone's own echoes by 0.05 dB per ping. Playing the 16 browser pings in a loop shows that it takes a still wall at 0.10 m for a part of the phone after about 145 pings, which is 12 seconds. From 0.20 m on it still finds the wall after 60 seconds. The G0 recordings are therefore 5 seconds long.
- **Temperature.** The frozen estimator uses 343 m/s, as the prototype did. One degree changes a range by 0.17 %, which is 1.5 mm at 0.90 m. The temperature is stored with each recording and not used yet.

#### Gate G0 procedure

1. **Build.** Commit the code first and install the app from that commit, so the recordings do not carry a commit marked `-dirty`.
2. **Phone.** The settings of the Environment section, with Do Not Disturb on.
3. **Form.** On the Record page: experiment id `G0`, target `wall`, measured with `tape`, length 5 seconds. The signal stays at its defaults: the prototype chirp, the bottom loudspeaker, the unprocessed source, media volume 10.
4. **Seven recordings**, at 0.10, 0.20, 0.30, 0.40, 0.50, 0.70 and 0.90 m. Hold the phone as in the browser calibration: its bottom edge faces the wall and its long axis is perpendicular to it. Measure with the tape from the bottom edge to the wall, enter the distance, tap Record, and hold still until the recording ends.
5. **One control recording** with the experiment id `G0-open` and the distance left empty: the phone points into open space, with nothing nearer than 1.5 m.
6. **On the computer:**

```bash
cli/build/install/surround/bin/surround pull
cli/build/install/surround/bin/surround range --experiment G0 --within 0.02
cli/build/install/surround/bin/surround profile --experiment G0
cli/build/install/surround/bin/surround regress add --experiment G0
cli/build/install/surround/bin/surround regress add --experiment G0-open
cli/build/install/surround/bin/surround regress
```

- **`range`** prints one row per recording: the true distance, the phone's distance, the computer's, the error, and whether the two analyses are equal. With `--within` it gives the gate's verdict. It writes a table and a plot of error against distance to `data/reports/`.
- **`profile`** prints the strongest echoes of each recording and writes the echo level against range as a table and a plot.
- **`regress add`** lists recordings in the regression set; `regress` runs the set and ends with status 0 only if every entry passes.
- **`browser-cal`** prints the table above from the reports in `prechecks/reports/`.
- **`simulate DIR --distance 0.5`** writes a synthetic recording into `DIR`.

Where a command takes recordings, each one is a folder, a name, a part of a name or `latest`, and `--experiment ID` names every recording of that experiment.

### M5: Band probe

- **E1.0.** A capability record: declared sample rates, the near-ultrasound and unprocessed-source flags, output devices, and the microphone list with positions.
- **E1.1 and E1.4.** Exponential sine sweep 1–24 kHz at three levels, per loudspeaker, microphone and audio source. `response` deconvolves the sweep and reports the magnitude response of the direct path, harmonic distortion against level, and the −10 and −20 dB frequencies.
- **E1.2.** Chirps in 2 kHz sub-bands from 8 to 24 kHz, 64 pings each. `snr` reports echo level, noise level and their ratio per sub-band.
- **E1.3.** Playback and capture requested at 48, 96 and 192 kHz with tones at 30 and 40 kHz and a 20–45 kHz sweep. `spectrum` shows what was captured above 24 kHz, and the grant shows what the phone really opened.
- **E1.5.** A trial screen that plays the candidate band or silence in random order, 20 trials per listener, and logs the answers. This screen is an addition to item 4 of the research plan, which lists only E1.0–E1.4.
- **E1.6.** A continuous-playback mode at the operating level, for measurement with the calibrated microphone.
- `band-report` collects all of the above into one report folder per phone.

### M6: Signal options

- Upward and downward chirp pairs, amplitude ramps at the chirp edges, and randomised ping timing, all as fields of `SignalSpec`.
- `EchoProfiler` handles a pair as two profiles with opposite range bias, which E2.5 needs.
- **Checks.** A synthetic moving reflector gives opposite range offsets for the two chirp directions, and their mean is unbiased. A second synthetic sonar with different random timing does not produce a stable false echo.

## Verify on the device

These assumptions were reasonable but untested on the Galaxy S21 when the plan was written. Each one has a fallback, and none is trusted until its milestone has checked it. The last column is filled in as the checks are made.

| Assumption | Checked in | If it fails | Outcome on the Galaxy S21 |
| --- | --- | --- | --- |
| A static looped buffer repeats exactly, with no gap at the loop point | M2 | Streaming mode with a dedicated writer thread | Holds: no shift in three 60-second runs |
| `AudioTrack` and `AudioRecord` run 60 seconds without losing a sample | M2 | AAudio through the NDK, behind the same interface | Holds, in static and in streaming mode, while the screen is on |
| The unprocessed source and float capture are granted | M2 | Voice-recognition source and 16-bit capture, recorded as such | Holds: both are granted |
| Left and right channels map to fixed loudspeakers in portrait | M2 | Store the mapping per orientation, or play on both | Holds by level: right is the bottom loudspeaker. The covering test is still open |
| System sound effects such as Dolby Atmos do not alter the signal when switched off in Settings | M2, E1.4 | Document the required settings; compare on and off | Open. The effects were off in every run; normal and low-latency playback differ by 4 dB, which E1.1 examines |
| Audio and sensor timestamps share one clock | M3 | Estimate the offset per recording from the tap at its start | Holds: the accelerometer trails the microphone by 4.8 ms on average, 1.5 to 8.9 ms, over eight vibration pulses |
| `adb` can read the app's files folder on Android 15 | M3 | Pull through `run-as`, or use the zip export | Holds: `pull` copied ten recordings without it |
| The core gives bit-identical results on the phone and the computer | M4 | Accept the stated tolerances and report them | Holds so far: the self-test digest is equal on the computer, the emulator and the phone (checked in M1), and the range analysis of a recording equals the computer's to the last bit, both for one made on the emulator and for one made on the Galaxy S21. Gate G0 checks it again on each wall recording |

## Environment

The computer needs nothing beyond what Android Studio installed, and the phone needs three settings.

- **Java.** No system Java is installed. Command-line builds use Android Studio's bundled runtime: `export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"`. The command-line tool is built by Gradle and needs the same variable when it runs.
- **adb.** It is at `~/Library/Android/sdk/platform-tools/adb` and is not on the `PATH`. The command-line tool finds it through `android/local.properties`.
- **Phone.** Developer options and USB debugging on; Dolby Atmos, the equaliser and Adapt Sound off; Do Not Disturb on during recordings. The screen must stay on while audio runs, which the app arranges itself.
- **Not needed yet.** The NDK and the Rust Android targets are installed only if the Rust decision is taken.

## After Gate G1

Work items 7–11 get their own plan once the band is chosen. Three things built here are designed with them in mind:

- **The detector is developed offline.** `EchoProfiler` and the regression command already run over stored recordings, which is how items 7 and 8 are meant to be developed.
- **The engine can run without a screen.** `AudioEngine` has no user-interface dependency, so item 11 can move it into a foreground service unchanged.
- **Haptics and audio share a clock.** The timing record lets E4.4 measure what the vibration motor adds to the microphone signal.
