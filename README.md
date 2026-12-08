# Surround: smartphone sonar as a secondary travel aid

This research project measures how far an unmodified Android phone can serve as a secondary travel aid for people with visual impairment, using only its own loudspeaker and microphone as a sonar. The aid is meant to be used next to a long cane, not instead of it. The goal is a paper on arXiv with open data and code.

> **This is research, not a mobility aid.** Nothing in this repository is safe to rely on for travel. The aid under study is a secondary aid and is never to be used without a cane or a guide dog.

## The question

An obstacle returns an echo, but a drop-off returns nothing. An aid that stays silent in front of a staircase is dangerous, so this aid has three states, "obstacle", "ground confirmed" and "unknown", and no silent state that means safe.

The research asks from how far, and on which surfaces, a phone can tell that the floor ends, and whether that warning distance is longer than the distance a person needs to stop. Obstacle detection by phone sonar is already published; it is rebuilt here as an open, reproducible baseline.

The phone is held like a long cane: the arm extended forward, the phone at about 45° to the ground, the loudspeaker end pointing forward and down. Sound then travels both down and ahead.

## Status

As of December 2026 the proposal and the plan are written, and the research code is not started.

- **Done:** the research proposal, the research plan, and a browser prototype with wall measurements on one phone (in `prechecks/`).
- **Next:** Phase 0 of the plan, which is the native Android recorder app and the offline analysis toolbox.

## Documents

The two documents in this repository are the source for the research. Change them here.

| File | Content |
| --- | --- |
| [research-proposal.md](research-proposal.md) | Motivation, related work, preliminary results, research questions, approach, safety and ethics, references |
| [research-plan.md](research-plan.md) | Phases, experiments and decision gates, equipment, test sites, metrics, risks, software work items, paper outline |

![Research roadmap: six phases and four decision gates](figures/research-roadmap.svg)

## Repository layout

```
README.md
research-proposal.md
research-plan.md
figures/            diagrams used by the two documents
prechecks/          browser prototype behind the preliminary results
  public/           the test pages
  reports/          measurements saved from the phone
  tools/            offline analysis script
  serve.mjs         local development server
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

## Planned implementation

The research software is a native Android app in Kotlin, chosen for full control of the audio path: sample rate, microphone, audio source and the system's own processing. The matched filter and the detectors live in a processing core with no Android dependencies, so the same code runs in the app and in a command-line tool on the computer. Algorithms that outgrow Kotlin are written in Rust behind the same interface.

## Licence

No licence has been chosen yet for the code or for the data.
