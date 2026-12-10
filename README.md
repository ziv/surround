# Surround: smartphone sonar as a secondary travel aid

This research project measures how far an unmodified Android phone can serve as a secondary travel aid for people with visual impairment, using only its own loudspeaker and microphone as a sonar. The aid is meant to be used next to a long cane, not instead of it. The goal is a paper on arXiv with open data and code.

> **This is research, not a mobility aid.** Nothing in this repository is safe to rely on for travel. The aid under study is a secondary aid and is never to be used without a cane or a guide dog.

## The question

An obstacle returns an echo, but a drop-off returns nothing. An aid that stays silent in front of a staircase is dangerous, so this aid has three states, "obstacle", "ground confirmed" and "unknown", and no silent state that means safe.

The research asks from how far, and on which surfaces, a phone can tell that the floor ends, and whether that warning distance is longer than the distance a person needs to stop. Obstacle detection by phone sonar is already published; it is rebuilt here as an open, reproducible baseline.

The phone is held like a long cane: the arm extended forward, the phone at about 45° to the ground, the loudspeaker end pointing forward and down. Sound then travels both down and ahead.

## Status

As of December 2026 the three planning documents are written, milestones M1, M2 and M3 of the implementation plan are done, and the software of M4 is built. The app plays and captures sound, proves that no sample was lost, and stores recordings that the command-line tool copies to the computer, inspects and analyses.

- **Done:** the research proposal, the research plan, the implementation plan, and a browser prototype with wall measurements on one phone (in `prechecks/`).
- **Done, M1:** the processing core, ported from the prototype and checked against it bit for bit; the command-line tool with a self-test; the app, which runs the same self-test on the phone.
- **Done, M2:** the audio engine and a diagnostic screen. On the Galaxy S21 the prototype chirp runs for 60 seconds without a lost sample, with the unprocessed source and float capture. The [implementation plan](implementation-plan.md) lists the measurements.
- **Done, M3:** the recorder. A recording is a folder with the raw microphone samples, the samples that were played, the motion sensors and the metadata; the command-line tool pulls it over USB and inspects it. On the Galaxy S21 a 60-second recording reaches the computer whole and without a lost sample, audio and motion share a clock to within about 5 ms, and the privacy filter leaves nothing below 5.5 kHz in the stored file. All of this was checked with the phone at rest.
- **Built, M4:** the offline toolbox. The command-line tool gives the echo level against range, the distance against the ground truth and a pass/fail table over a regression set. The app stores its own range analysis in each recording, and the tool compares it with its own; on the emulator and on the phone the two are equal to the last bit.
- **Next:** Gate G0, which closes M4. The wall of the browser calibration is recorded again with the app at 0.1–0.9 m; the errors must be within 2 cm, and the phone and the computer must give the same distances. The [implementation plan](implementation-plan.md) gives the procedure.

## Who does the research

This is joint research by Ziv Perry and Claude, an AI model made by Anthropic.

- **Ziv Perry** leads the research: Ziv sets its questions and its direction, takes the decisions, and makes every measurement that needs a person and a phone. Responsibility for the research, including its safety and ethics, rests with Ziv.
- **Claude** works on it through Claude Code, at the time of writing as the Claude Fable 5.2 model. Claude reviews the literature, drafts the documents, writes the software and the analyses, runs the scripted checks on the phone, and reports what they show.
- **In the paper.** arXiv does not accept an AI model as a listed author. The paper therefore lists its human authors, and a contribution statement says what Claude did and with which model versions.

## Documents

The documents in this repository are the source for the research. Change them here.

| File | Content |
| --- | --- |
| [research-proposal.md](research-proposal.md) | Motivation, related work, preliminary results, research questions, approach, safety and ethics, references |
| [research-plan.md](research-plan.md) | Phases, experiments and decision gates, equipment, test sites, metrics, risks, software work items, paper outline |
| [implementation-plan.md](implementation-plan.md) | Software design decisions, module layout, recording format, and milestones M1–M6 up to Gate G0 and the band probe |
| [test-rig.md](test-rig.md) | Design of the test rig, not built yet: a motorised trolley that carries the phone on a moving arm, reads its distance from a printed scale on the floor and is run from the computer, so that series of experiments repeat without a person |

![Research roadmap: six phases and four decision gates](figures/research-roadmap.svg)

## Repository layout

```
README.md
LICENSE               GPL version 3, for the code
LICENSE-CC-BY-SA-4.0  CC BY-SA 4.0, for the research
research-proposal.md
research-plan.md
implementation-plan.md
test-rig.md
figures/              diagrams used by the documents
android/              the research software
  app/                Android app
  core/               processing core, pure Kotlin
  cli/                command-line tool for the computer
data/                 recordings and reports (not in git), regression manifest (in git)
prechecks/            browser prototype behind the preliminary results
  public/             the test pages
  reports/            measurements saved from the phone
  tools/              offline analysis script
  serve.mjs           local development server
```

## Preliminary results

The numbers below come from the browser prototype on one Samsung Galaxy S21, with a linear 10–18 kHz chirp of 30 ms at a 48 kHz sample rate. The data set is small: 10 measurements against one wall, 16 pings each.

- **Range.** The error is at most 1.6 cm over 0.1–0.9 m.
- **Level.** The wall echo is about −28 dB relative to the direct path at 1 m and falls as 1/r.
- **Directivity.** The beam is very wide. Tilting the phone by about 35° costs only 0–4 dB, and the phone measures the shortest distance to the wall, not the distance along its own axis.

Not measured yet: a second phone, the 18–24 kHz band, distances beyond 0.9 m, walking, ambient noise, obstacles other than a wall, and any kind of drop-off. The proposal gives the full list and the method.

## The prechecks prototype

`prechecks/` holds the web pages that were used to find out what the phone can do before the research was planned. It is kept as the source of the preliminary results and is not developed further. The pages are in Hebrew.

| Page | Purpose |
| --- | --- |
| `index.html` | Capability check: raw microphone access, loudspeaker frequency range, sensor rate |
| `sonar.html` | Echo meter |
| `cal.html` | Distance calibration against a wall; produced the files in `reports/` |
| `cane.html` | Sound cane: reports the nearest clear echo |
| `scan.html` | Room scan, from an earlier room-mapping attempt |

To run it:

```bash
node prechecks/serve.mjs
```

- **On the computer:** open `http://localhost:8080`.
- **On the phone:** connect to the same network and open the `https://<LAN-IP>:8443` address that the server prints. The browser warns about the certificate, because it is self-signed. HTTPS is needed because the microphone and the motion sensors work only in a secure context.
- **Requirements:** Node.js (tested with v26) and `openssl`. The server creates its certificate in `prechecks/.certs/` on first run.
- **Output:** each report the phone sends is saved in `prechecks/reports/`.

The prototype plays chirps in the audible 10–18 kHz band, which most people under 40 can hear.

## Research software

The research software is a native Android app in Kotlin, chosen for full control of the audio path: sample rate, microphone, audio source and the system's own processing. The matched filter and the detectors live in a processing core with no Android dependencies, so the same code runs in the app and in a command-line tool on the computer. Algorithms that outgrow Kotlin are written in Rust behind the same interface.

The code lives in `android/`. The [implementation plan](implementation-plan.md) gives the design decisions and the order of work.

To build and check it:

```bash
cd android
./gradlew check
./gradlew :cli:run --args="selftest"
```

- **`check`** runs the tests of the core, including an exact comparison with the browser prototype on the same input.
- **`selftest`** prints a pass table and a digest. The app shows the same table on the phone, and equal digests mean the phone and the computer computed identical numbers.
- **Java:** Gradle needs a JDK to start. The runtime bundled with Android Studio works; point `JAVA_HOME` at it.

The app opens on the audio diagnostic. It plays the 10–18 kHz chirp of the prototype, which is audible, and reports whether any sample was lost. With a phone connected over USB the same run starts from the computer:

```bash
adb shell am start -S -n com.zivperry.surround/.MainActivity --es run diag --ei seconds 60
adb logcat -d -s Surround
```

The Record page stores a recording. The signal and the ground truth are entered first, and the form locks when the recording starts. The command-line tool then copies the recordings to `data/recordings/` and inspects them:

```bash
cd android
./gradlew :cli:installDist
cli/build/install/surround/bin/surround pull
cli/build/install/surround/bin/surround inspect latest
```

- **`pull`** copies what is not yet on the computer and compares every file's size with the phone's.
- **`inspect`** prints the metadata, the integrity measures as the phone counted them and as they come out of the stored samples, and the position of the direct path period by period.
- **`tap`** is the clock check: it times one tap or vibration pulse in the microphone signal and in the accelerometer.
- **Void recordings.** A recording in which a sample was lost, the microphone was silenced or the volume changed is marked void and must not be used.

The same tool analyses the recordings. It writes its tables and plots to `data/reports/`:

```bash
cli/build/install/surround/bin/surround profile latest
cli/build/install/surround/bin/surround range --experiment G0 --within 0.02
cli/build/install/surround/bin/surround regress
```

- **`profile`** gives the echo level against range of one or more recordings: the strongest echoes, a table and a plot.
- **`range`** compares the distance each recording gives with its ground truth, and the app's own analysis with the one made on the computer. With `--within` it is a gate: it ends with status 0 only if every error is within that many metres.
- **`regress`** runs the regression set, a list of recordings with known answers in `data/regression.json`, and prints a pass/fail table. `regress add` lists recordings in it.
- **`browser-cal`** reads the wall calibration of the browser prototype again with the estimator that Gate G0 uses.
- **`simulate`** writes a synthetic recording of a wall at a known distance, so the tools can be tried without a phone and without the recorded data.

`surround help` lists every command with its options.

## Licence

Two licences apply, according to the kind of content.

| Content | Licence | Full text |
| --- | --- | --- |
| **Code:** everything in `android/`, and the pages, scripts and server in `prechecks/` | GNU General Public License, version 3 (`GPL-3.0-only`) | [LICENSE](LICENSE) |
| **Research:** the documents in the repository root, the figures in `figures/`, and the measurement reports in `prechecks/reports/` | Creative Commons Attribution-ShareAlike 4.0 International (`CC-BY-SA-4.0`) | [LICENSE-CC-BY-SA-4.0](LICENSE-CC-BY-SA-4.0) |

Copyright © 2026 Ziv Perry.

- **Code.** It is free software: you can redistribute it and modify it under the terms of the GNU General Public License as published by the Free Software Foundation, version 3. It is distributed in the hope that it will be useful, but without any warranty; without even the implied warranty of merchantability or fitness for a particular purpose.
- **Research.** You may share and adapt the material, also commercially, if you give credit, link to the licence, say what you changed, and release your adaptation under the same licence.
- **Third-party files.** The Gradle wrapper (`android/gradlew`, `android/gradlew.bat` and `android/gradle/wrapper/`) comes from the Gradle project and stays under the Apache License 2.0.
