# Research Plan: Smartphone Sonar as a Secondary Travel Aid

Dec 9, 2026 · Ziv Perry and Claude (Anthropic) · [CC BY-SA 4.0](https://creativecommons.org/licenses/by-sa/4.0/)

This plan turns the research questions of the [research proposal](research-proposal.md) into experiments that can be run in and around a home, with one phone and inexpensive equipment.

## At a glance

The plan has six phases and four decision gates, and the gates, not the calendar, decide when a phase is finished.

![Research roadmap: six phases and four decision gates](figures/research-roadmap.svg)

Phases 0 and 1 are strictly sequential. After the band is chosen at G1, obstacle sensing, floor sensing and the human tests proceed side by side. G3 compares the device's warning distance with the human stopping distance, and that comparison decides whether the paper may claim drop-off detection.

## Ground rules

Four rules hold for every experiment in this plan.

1. **Home-scale only.** Every experiment runs in a room, a corridor, a stairwell, at a table edge, or on the pavement outside. Nothing needs an anechoic room or laboratory instruments.
2. **Nobody walks towards a real drop-off relying on the device.** At stairs, kerbs and edges the phone is on a tripod, a pole or a tethered trolley. Human stopping behaviour is measured separately, on flat ground, with alarms injected by software.
3. **Raw data is kept, always.** Each recording stores the raw microphone samples, the motion-sensor stream and a metadata record. A bad recording is marked void, never deleted.
4. **Ground truth comes first and from another instrument.** The true distance is measured with a tape or a laser meter and entered before the recording starts, so the sonar result cannot influence it.

Two further rules protect the validity of the numbers:

- **Thresholds are frozen before the test data is recorded.** Recordings are split into a development set, used to tune detectors, and a held-out set recorded afterwards and used only for the reported results.
- **One variable changes at a time.** A recording differs from its reference recording in a single factor: distance, target, band, surface, grip or noise.

### Standard posture

Every experiment assumes one way of holding the phone, unless it varies the posture on purpose: the arm extended forward, the phone at about 45° to the ground, the loudspeaker end pointing forward and down, as a long cane is held. Sound then travels both down and ahead.

On a tripod or a boom the same posture is reproduced by placing the phone at hand height and tilting its axis 45° below horizontal. Hand height and forward reach are measured once on the experimenter in this posture and written in the logbook; they are expected to be about 1 m and 0.4–0.6 m.

## Phase 0: Measurement infrastructure

Before the first experiment, a native Android app must record any test signal as raw audio together with motion data, and a computer must replay every recording through the same detectors. The app is written in Kotlin, because the research needs full control of the audio path: sample rate, microphone, audio source and the system's own processing. The earlier browser prototype is kept only as the source of the preliminary results.

| Item | What it does | Done when |
| --- | --- | --- |
| Recorder app (Kotlin) | Plays a configurable signal (band, duration, shape, level, ping rate, loudspeaker) and records raw samples from a chosen microphone and audio source, with orientation and acceleration and a metadata record holding the label and the ground truth | A 60-second recording reaches the computer intact, with no dropped audio blocks |
| Processing core | The matched filter and the detectors, in a module with no Android dependencies, so the same code runs inside the app and on the computer. Written in Kotlin first; algorithms that outgrow it are written in Rust behind the same interface | The phone and the computer give identical output for the same recording |
| Offline toolbox | A command-line tool that runs the processing core over stored recordings, prints tables and draws the standard plots | The wall calibration, re-recorded with the app, reproduces within 2 cm |
| Regression set | A fixed list of recordings with known answers that every detector change is run against | One command prints a pass/fail table |
| Ground-truth kit | Tape, laser meter, floor marks every 0.5 m, and a side camera for walking trials | The position of a walking person is known within 10 cm at any moment |
| Logbook | One line per recording session: date, site, temperature, what was varied, anything odd | Kept from the first session |

**Gate G0.** The wall calibration is reproduced with the native app, and the offline toolbox gives the same distances as the phone.

## Phase 1: Band characterisation

This phase decides whether the sonar can run above the range of human hearing on this phone, and falls back to the audible band with evidence if it cannot. It separates three possible limits: the loudspeaker, the microphone, and the Android audio path between them and the app.

| ID | Experiment | Setup | Output |
| --- | --- | --- | --- |
| E1.0 | Declared capabilities | Read what the device reports: supported sample rates, the near-ultrasound and unprocessed-source flags, the list of microphones with their positions | One capability record per phone |
| E1.1 | Speaker-to-microphone response | Phone suspended or on a soft surface, no reflector within 1 m. Exponential sine sweep 1–24 kHz at three output levels, from each loudspeaker to each microphone | Magnitude response of the direct path; harmonic distortion against level; the frequency where the response falls 10 and 20 dB below its mid-band value |
| E1.2 | Echo signal-to-noise ratio by band | Wall at 1.00 m. Chirps in 2 kHz sub-bands from 8 to 24 kHz, 64 pings each | Echo level, noise level and their ratio for each sub-band |
| E1.3 | Sample-rate probe | Open playback and capture at 48, 96 and 192 kHz. Play tones at 30 and 40 kHz and a 20–45 kHz sweep | Whether content above 24 kHz is really emitted and captured, or silently resampled and filtered. Published work expects a stock phone to fail this test |
| E1.4 | Processing-path probe | Repeat E1.1 for each Android audio source (unprocessed, voice recognition, camcorder, default), with the platform echo canceller, noise suppressor and gain control switched off | Which combination gives a linear, time-invariant path and the widest band |
| E1.5 | Audibility and artefacts | Each candidate band at the operating level, listener at 0.3 m and 1 m. Sound on or off in random order, 20 trials per listener, listeners of different ages | Fraction of correct answers per listener and band; a note on clicks or buzz; the level of any leaked sound below the band, read from the recording |
| E1.6 | Emitted level | Calibrated microphone at 10 cm and at ear distance, for each candidate band | Sound pressure level, compared with the public exposure limit |
| E1.7 | Other phones | E1.0–E1.2 on every other Android phone that can be borrowed | The same record and curves per model |

E1.5 needs no instrument, only people. E1.6 needs the optional calibrated microphone; without it the level is reported as unknown and the operating level is kept at the lowest value that passes E1.2.

Output level is a variable throughout this phase. At high volume the amplifier distorts, and a nominally inaudible signal then leaks audible sound, so the operating level is the lowest one that passes E1.2, not the loudest the phone can produce.

**Gate G1: band decision.** The operating band is the highest candidate that meets all three conditions:

- the wall echo at 1 m is at least 25 dB above the noise in a single ping (the browser prototype reaches about 32 dB in 10–18 kHz);
- the usable bandwidth is at least 3 kHz;
- no adult listener in E1.5 scores above chance at the operating level.

Because the app controls the whole audio path, a band that fails on every audio source and sample rate fails because of the hardware. The study then continues in the audible band and reports the limit as a finding.

## Phase 2: Obstacle detection

This phase measures how far away the phone detects realistic obstacles, first with the phone fixed and then while walking, and how often it raises an alarm when nothing is there.

### Target set

The same targets are used throughout, so results are comparable across bands, phones and conditions.

| Target | Represents | Made from |
| --- | --- | --- |
| Wall | Large flat surface | Any bare wall |
| Glass | Surface a camera can miss | Window or glass door |
| Panel 50 × 50 cm | Sign, small flat object | Stiff cardboard |
| Pole 2 cm, 4 cm, 11 cm | Sign post, bollard, lamp post, tree | Broomstick and plastic pipes, 1.5–2 m long |
| Person | Pedestrian, facing and side-on | A volunteer standing still |
| Chair | Furniture with gaps | Any chair |
| Soft target | Clothing, curtain | Coat on a stand |
| Head-level obstacle | Branch, shelf, open cabinet door | Cardboard box hung at 1.6 m |
| Low obstacle | Ascending step, box on the floor | Box 30 cm high |

### Experiments

| ID | Experiment | Setup | Output |
| --- | --- | --- | --- |
| E2.1 | Static detection range | Phone on a tripod in the standard posture. The wall and the 11 cm pole are repeated with the axis horizontal, for comparison. Each target at 0.25, 0.5, 1, 1.5, 2, 3 and 4 m. 32 pings, three repetitions | Echo level against range for each target, relative to the wall; probability of detection against range; range error |
| E2.2 | Open-space false alarms | The largest open area available, nothing but ground within 5 m. Five minutes hand-held in each of three grips | False alarms per minute, with the detector thresholds from E2.1 |
| E2.3 | Beam pattern | 4 cm pole at 1 m. Phone rotated in 15° steps over ±90° in azimuth and in elevation, angles taken from the motion sensors | Echo level against angle for each candidate band, and in particular the loss at 45° off axis, where the floor below and the path ahead lie in the standard posture |
| E2.4 | Walking approach | Walk towards the wall, the 11 cm pole, the person and the head-level obstacle from 5 m, at a slow and a normal pace. Ten runs each, floor marks and side camera for position | Distance at first detection; fraction of pings in which the target is tracked; range error while moving |
| E2.5 | Range bias from motion | Same runs as E2.4, alternating upward and downward chirps | Measured range offset between the two chirp directions against walking speed; closing speed estimated from it |
| E2.6 | Passing, not approaching | Walk 0.6 m from a wall, parallel to it, for 10 m; then along a corridor | Alarms per minute for obstacles that are near but not on a collision course |

E2.5 exists because a moving reflector shifts the frequency of the echo, and a chirp turns a frequency shift into a range error. At 1.2 m/s the prototype's 30 ms, 8 kHz chirp is biased by about 6 cm. A 4 kHz chirp near 20 kHz would be biased by about 18 cm. Upward and downward chirps are biased in opposite directions, so a pair cancels the error and measures closing speed at the same time.

E2.6 exists because the beam is very wide. In a corridor the side walls are always the nearest echo, so an alarm based on distance alone would never stop. The detector therefore alerts on time to contact, which is range divided by closing speed, and E2.6 measures whether that removes the alarms from surfaces the user is walking past.

**Gate G2.** Thresholds are frozen when, on the development set, the wall, the person and the 11 cm pole are detected at 2 m or more in at least 95% of walking approaches, and E2.2 gives at most one false alarm in five minutes. The held-out runs are recorded after that.

## Phase 3: Floor return and drop-off detection

This phase answers the central question of the research: from how far away, and on which surfaces, the phone can tell that the floor ends. Each of the three candidate mechanisms gets its own static experiment before any moving test.

### Static experiments

| ID | Experiment | Setup | Output |
| --- | --- | --- | --- |
| E3.1 | Floor echo against height and tilt | Phone on a pole at 0.6, 0.8, 1.0, 1.2 and 1.4 m. Axis pointing down, then tilted 30°, 45°, 60° and 90°. Surfaces: tile, wood or laminate, rug, concrete, asphalt, paving stones, grass, gravel | Level and range of the floor echo for each surface; whether the floor follows the mirror law measured on the wall |
| E3.2 | Backscatter from the ground ahead | The E3.1 recordings in an open area, 200 pings averaged. Control: the same position with a thick blanket laid on the ground 1–2 m ahead | Ground return against slant range for each surface, relative to the noise floor. A level change with the blanket proves the return comes from the ground |
| E3.3 | Scale model of an edge | Phone 0.4 m above a table, moved towards the edge in 5 cm steps from 0.6 m before it to 0.2 m beyond it. Repeated on a 15 cm platform on the floor | The jump of the floor range at the edge; the level of the edge echo against distance to the edge |
| E3.4 | Descending stairs | Phone on a tripod at hand height, at 2.0, 1.5, 1.0, 0.75, 0.5, 0.25 and 0 m before the top step. Tilt 30°, 45° and 60°, 100 pings each. Control: the same positions in a flat corridor | The difference between the stair profile and the flat profile at each distance; whether a periodic series of edge echoes is visible |
| E3.5 | Kerb | E3.4 at a kerb, from the pavement side | The same comparison for a single drop of 10–15 cm |

### Moving experiments

| ID | Experiment | Setup | Output |
| --- | --- | --- | --- |
| E3.6 | Floor tracking on flat ground | Hand-held walking, 20 m, on each indoor and outdoor surface, three grips | Fraction of time in the "ground confirmed" state; variation of the measured height with the step cycle; false "unknown" events per minute |
| E3.7 | Approach to a drop-off | Phone in the standard posture on a boom that reaches 0.5 m ahead of a trolley. The trolley is tethered so that its wheels stop 0.2 m before the edge, and pushed at 0.5, 0.8 and 1.2 m/s towards the stairs and the kerb | Position of the wheels when the alarm fires, as a distribution; misses; all compared with the flat-ground false alarms from E3.6 |

In E3.7 the wheels stand for the user's toes and the boom for the extended arm.

### How many approaches

Zero misses in n approaches bound the miss rate below 3/n with 95% confidence. Fifty approaches can therefore only show a miss rate below 6%. To claim a miss rate below 1%, E3.7 needs 300 approaches with no miss, which is about two hours at 20 seconds per run.

**Gate G3: the drop-off claim.** The paper claims drop-off detection only for the surfaces and mechanisms where the held-out E3.7 runs give a warning distance longer than the measured human stopping distance from Phase 5. Where they do not, the paper reports the measured limit, and the aid is described as an obstacle detector whose "unknown" state covers loss of the floor.

## Phase 4: Robustness

This phase repeats a fixed subset of Phases 2 and 3 under the conditions of real use and reports how much each one costs. The subset is the wall and the 11 cm pole at 1 and 2 m from E2.1, and the floor echo on tile at 1.0 m from E3.1.

| ID | Condition | How it is produced at home | Output |
| --- | --- | --- | --- |
| E4.1 | Ambient noise | Recorded street and café noise played through a loudspeaker at three levels; then real sources with high-frequency content: running tap, shower, vacuum cleaner, hair dryer, jingling keys | Loss of signal-to-noise ratio and of detection range for each source |
| E4.2 | Wind | Outdoors on a windy day; indoors with a fan across the microphone | The same |
| E4.3 | Grip, case and clothing | Three grips; with and without a case; with a glove; with a finger partly over the loudspeaker or the microphone | Change in the direct path and the self-echoes; whether the detector moves to "unknown" instead of failing silently |
| E4.4 | The phone's own vibration | Recording while each haptic pattern plays | In-band noise added by the vibration motor. If it costs range, pings and vibration are interleaved |
| E4.5 | Two devices | Two phones running the sonar 1 m and 3 m apart | Rate of false echoes from the other device; effect of randomised ping timing |
| E4.6 | Endurance | 30 minutes of continuous operation | Battery drop, temperature, number of audio dropouts |
| E4.7 | Other phones | The subset on each additional Android phone, after its own Phase 1 | Detection range and floor echo per model |

Temperature needs no experiment. The speed of sound changes by about 0.17% per °C, which is 1.7 mm per metre of range, and the logbook records the temperature of each session.

## Phase 5: Feedback and user evaluation

This phase measures the human half of the system: whether a person can read the haptic signals while walking, and how far they travel between an alarm and a full stop. It has a home stage with sighted volunteers and a later stage with cane users that needs ethics approval.

### Stage 5a: home pilot with sighted volunteers

| ID | Experiment | Setup | Output |
| --- | --- | --- | --- |
| E5.1 | Reading the haptic patterns | Volunteer walks on flat ground holding the phone. The software plays the three state patterns and four proximity levels in random order, 30 trials each; the volunteer names what they felt | Confusion matrix of the patterns; the patterns are redesigned until every state is recognised in at least 95% of trials |
| E5.2 | Stopping distance after an alarm | Volunteer walks a 10 m flat track at their own pace, eyes closed or blindfolded, a spotter within arm's reach. The software raises an "unknown" alarm at a random point, with no real hazard | Distance travelled between the alarm and standstill, as a distribution, against walking speed. This is the stopping distance that Gate G3 compares with the device's warning distance |
| E5.3 | Soft-obstacle course | A 10 m track with three foam or cardboard obstacles at random positions, one of them at head level. Alert distance 0.5, 1.0 and 1.5 m. Blindfolded, with a spotter | Contacts per run; walking speed as a percentage of the volunteer's preferred speed; false stops |
| E5.4 | Heartbeat pulse, on or off | E5.3 repeated with and without the periodic "ground confirmed" pulse | Detection time of a deliberately killed app; workload and preference |

After E5.3 each volunteer fills in a workload questionnaire (NASA-TLX) and a usability questionnaire (SUS).

E5.2 is the reason no person ever has to approach a real edge. The device's warning distance comes from the trolley at real drop-offs in E3.7, and the human stopping distance comes from software alarms on flat ground. The two are combined on paper.

### Stage 5b: evaluation with cane users

Blindfolded sighted volunteers are not a substitute for people who travel without sight every day: they walk more slowly, trust the device differently and have no cane skills. Stage 5b therefore needs participants with visual impairment and an orientation and mobility instructor.

- It starts with interviews about where a secondary aid would be used and which false alarms are tolerable.
- Supervised trials follow, on flat routes, with the long cane in the other hand at all times.
- It requires ethics approval and informed consent, and it is outside the home-only scope of this plan. The first paper can be submitted without it and must then say so.

## Equipment

Everything required is household material plus a tripod and a laser meter; the optional items mainly add absolute sound levels and proof of what is emitted above 20 kHz. Costs are rough estimates from memory in US dollars, to be checked before buying.

### Required

| Item | Used for | Approx. cost |
| --- | --- | --- |
| Samsung Galaxy S21 and a power bank | The device under test | Owned |
| Computer with Android Studio and a USB cable | Builds and installs the app, receives recordings, runs the offline analysis | Owned |
| Tape measure, 5 m or longer | Ground truth, floor marks | 10 |
| Laser distance meter | Ground truth beyond 1 m, heights | 30–50 |
| Tripod with a phone clamp | All static experiments | 25 |
| Pole or boom, 1–1.5 m, with a second phone clamp | Height series in E3.1; overhang at edges in E3.3 and E3.7 | 15 |
| Painter's tape and a marker | Floor marks every 0.5 m, stop lines | 5 |
| Stiff cardboard, 50 × 50 cm and about 100 × 70 cm | Panel targets, soft obstacles | Free |
| Plastic pipes 4 cm and 11 cm, 1.5–2 m, and a broomstick | Pole targets | 15 |
| Cardboard boxes and string | Low obstacle, head-level obstacle | Free |
| Two thick blankets or a foam mattress | Absorber for unwanted reflections; the control in E3.2 | Household |
| Sturdy platform about 15 cm high and 1 m across | Scale-model step in E3.3 | Free to 20 |
| Second phone or camera on a small stand | Side video for position during walking trials | Household |
| Trolley with a tether cord: luggage trolley, pushchair or skateboard | Moving approaches to edges in E3.7 | Household |
| Bluetooth or desktop loudspeaker | Noise playback in E4.1 | Household |
| Sleep mask | Blindfold in Phase 5 | 5 |
| Room thermometer | Speed of sound, logbook | 5 |

### Optional

| Item | What it adds | Approx. cost |
| --- | --- | --- |
| Calibrated USB measurement microphone, flat to 20 kHz | Absolute sound pressure level for E1.6; an independent check of the emitted spectrum up to 20 kHz | 100–130 |
| Ultrasonic recorder or USB microphone sampling at 192 kHz or more | Proof of what is emitted between 20 and 24 kHz and above; detection of artefacts | 100–300 |
| Sound level meter | Ambient noise level in dBA for E4.1; phone apps are uncalibrated | 30–100 |
| One to three borrowed Android phones, ideally from another maker and one low-cost model | Generality across devices, E1.7 and E4.7 | Free |
| Turntable with a printed angle scale | Faster and more repeatable beam pattern in E2.3 | 15 |
| 40 kHz ultrasonic ranging module with a microcontroller | A conventional sensor measured on the same targets, as a baseline for the paper | 10–20 |

Without the first two optional items the study can still choose a band, because Gate G1 uses only ratios measured by the phone itself. It cannot then state absolute levels, and the paper must say so.

## Test sites

Seven kinds of place cover every experiment, and all of them exist in or next to an ordinary home.

| Site | Needed property | Experiments |
| --- | --- | --- |
| Largest room, furniture moved aside | A bare wall with 4 m of clear floor in front of it | E1.2, E2.1, E2.3 |
| Corridor | 5 m or more, ending in a wall | E2.4, E2.5, E2.6, E3.6 |
| Table or kitchen counter | A straight edge with a clear drop to the floor | E3.3 |
| Descending staircase, in the home or the building stairwell | A top landing with 2 m of flat floor before the first step, a handrail | E3.4, E3.7 |
| Rooms with different floors | Tile, wood or laminate, rug | E3.1, E3.6 |
| Pavement with a kerb, at a quiet hour | 10–15 cm drop, 2 m of flat pavement before it | E3.5, E3.7 |
| Open outdoor area: car park, yard, roof or park | Nothing but ground within 5 m; asphalt, paving, grass or gravel | E2.2, E3.1, E3.2 |

The staircase is the one site that not every home has. A building stairwell or a public staircase at a quiet hour replaces it, with a second person present.

## Data, metrics and statistics

Every number in the paper is computed by the offline toolbox from stored raw recordings, so anyone with the published data can reproduce it.

### What a recording contains

- Raw microphone samples for the whole recording, and the exact samples that were played. Recordings made while walking or outdoors are high-pass filtered at 6 kHz before they are stored, below every candidate band, so that no conversation is kept or published.
- Orientation and acceleration with timestamps on the audio clock.
- Metadata: experiment ID, site, target, true distance and how it was measured, band and signal parameters, loudspeaker, output level, grip, phone model, Android version and app build, temperature, free-text note.
- Whether it belongs to the development set or the held-out set, fixed when it is recorded.

### Metrics

| Question | Metric |
| --- | --- |
| How accurate is the range? | Bias and root-mean-square error against ground truth, static and moving |
| How far is a target detected? | Probability of detection against range at a fixed false-alarm rate; distance at first detection while walking |
| How often does it cry wolf? | False alarms per minute in open space and while passing surfaces |
| Is the floor confirmed when it is there? | Fraction of walking time in the "ground confirmed" state on flat ground |
| Is the end of the floor noticed in time? | Warning distance: position of the wheels relative to the edge when the alarm fires; miss rate |
| How fast is the system? | Delay from the ping to the start of the vibration |
| Can a person act on it? | Stopping distance after an alarm; contacts per run; walking speed as a percentage of preferred speed; NASA-TLX and SUS scores |

### Statistics

- Proportions such as detection and miss rates are reported with exact binomial 95% confidence intervals. Zero events in n trials are reported as "below 3/n".
- Distances are reported as median with the 5th and 95th percentiles, not as a mean alone, because the short tail of the warning distance is what matters for safety.
- Minimum sizes: three repetitions of 32 pings for a static condition, 10 runs for a walking condition, 300 approaches for the drop-off miss rate.
- Each result names the phones it was measured on. With one to four phones, differences between models are described, not tested.

## Risks and fallbacks

The largest risk is scientific: the floor ahead may simply return too little sound for a long-range drop-off warning. Each risk below has a sign that shows it early and a fallback that still leaves a publishable result.

| Risk | Early sign | Fallback |
| --- | --- | --- |
| No usable band above 18 kHz on this hardware | E1.2 fails Gate G1 above 18 kHz on every audio source and sample rate | Continue in the audible band at the lowest workable level and report the hardware limit; repeat Phase 1 on a second Android model |
| The ground ahead and the step edge return less than the noise | E3.2 and E3.4 show no difference between the drop-off and the flat control beyond 0.5 m | Drop-off sensing rests on the floor echo below the phone alone. The paper reports the measured limit and the short warning distance, and positions the aid as an obstacle detector with an "unknown" state |
| The wide beam raises constant alarms in corridors and rooms | E2.6 gives alarms while walking past walls | Alert on time to contact from the closing speed; ignore echoes whose range does not shrink |
| The floor echo is lost too often on flat ground | E3.6 shows "ground confirmed" for less than 90% of the time | Use the motion sensors to predict the floor range through the step cycle; restrict the claim to the surfaces that pass |
| Vibration disturbs the measurement | E4.4 shows in-band noise | Interleave pings and vibration, or blank the pings that overlap a pulse |
| Android stops or throttles the app when the screen is off | Dropouts in E4.6 | Run the sonar in a foreground service with a wake lock |
| Real-time processing is too slow or too power-hungry in Kotlin | Processing time per ping approaches the ping period in E4.6 | Move the processing core to Rust behind the same interface |
| Phones differ too much for one set of thresholds | E4.7 shows different self-echoes and levels | Per-device self-calibration at first run, which Phase 1 already produces |
| An audible band annoys the user or bystanders | E1.5 shows listeners hear the operating signal | Lower the level, lower the ping rate when nothing is near, and report audibility honestly |
| A volunteer is hurt | None acceptable | The ground rules: rigs at every real edge, a spotter for every blindfolded walk, soft obstacles only |

## Software work items

The software is a native Android app in Kotlin, with advanced algorithms in Rust if they are needed, and it is written in the order the experiments need it. The first four items unblock all of Phases 0 and 1.

1. **Project skeleton.** An Android project with three modules: the app, a processing core with no Android dependencies, and a command-line tool for the computer that uses the same core.
2. **Audio engine.** Synchronous playback and capture with explicit choice of sample rate, loudspeaker, microphone and audio source, platform audio effects off, and a count of every dropped block.
3. **Recorder screen.** Configurable signal, raw audio and motion capture, a metadata form with the ground truth, and export of each recording to the computer.
4. **Band probe.** The capability record, sine sweep, sub-band chirps, high sample rates and audio-source comparison of E1.0–E1.4, with one report file per phone.
5. **Offline toolbox.** Loads recordings, runs the processing core, prints tables and draws the standard plots: profile against range, echo level against distance, detection against range.
6. **Signal options.** Band as a parameter, upward and downward chirp pairs, amplitude ramps, randomised ping timing.
7. **Obstacle detector.** The matched filter and self-echo learning from the prototype, then range out to 4 m, echo tracking over time, closing speed and time to contact.
8. **Floor tracker and state machine.** Expected floor range from the recent track and the motion sensors; the three states; every failure path leading to "unknown".
9. **Haptics.** The three state patterns and the proximity scale; interleaving with the pings if E4.4 requires it.
10. **Trial runner for Phase 5.** Random pattern playback for E5.1, software alarms for E5.2, and a log of alarm and stop times from the motion sensors.
11. **The aid itself.** Detector, floor tracker and haptics together in a foreground service, logging everything it decides.

Items 1–6 contain no detection logic, so they can be finished and tested before any research question is answered. Items 7 and 8 are developed against stored recordings, with the regression set from Phase 0 guarding earlier results.

The move to Rust is a decision, not a default. It is taken for an algorithm when Kotlin cannot run it within the ping period on the phone, or when it needs numerical libraries that Kotlin lacks. The Rust code then replaces the core behind the same interface, and is built both for Android and for the command-line tool.

## Paper outline

Each experiment feeds one figure or table of the paper, so the paper can be drafted section by section as the phases close.

| Paper section | Content | Fed by |
| --- | --- | --- |
| 1. Introduction | The secondary-aid gap; the drop-off problem; contributions | The proposal |
| 2. Related work | Travel aids, acoustic sensing on phones, drop-off detection | The proposal |
| 3. What a phone can emit and hear | Response and echo signal-to-noise ratio against frequency for each phone; audibility; emitted level | E1.0–E1.7 |
| 4. System | Signal, matched filter, self-echo learning, chirp pairs, obstacle detector, floor tracker, state machine | Software items 6–9 |
| 5. Obstacle detection | Echo level and detection range by target; beam pattern; walking approaches; false alarms | E2.1–E2.6 |
| 6. Sensing the end of the floor | Floor echo by surface; ground backscatter; edge echoes; warning distance at stairs and kerb | E3.1–E3.7 |
| 7. Robustness | Cost of noise, wind, grip, vibration, a second device; other phones | E4.1–E4.7 |
| 8. Human response | Pattern recognition, stopping distance, obstacle course | E5.1–E5.4 |
| 9. Discussion and limitations | What the aid must never be relied on for; what remains for a study with cane users | Gates G1–G3 |
| Data and code | Public recordings, offline toolbox, the app | Phase 0 |
| Author contributions | What Ziv Perry did and what Claude, an AI model made by Anthropic, did; the model versions used | The history of this repository |

The research is joint work by Ziv Perry and Claude. arXiv does not accept an AI model as a listed author, so the paper lists its human authors and states Claude's part in the contribution statement.

The paper is written in English for arXiv, with electrical engineering (audio and speech processing, signal processing) or human-computer interaction as the candidate primary categories. The category and any conference or journal target are chosen once Gate G3 shows which result leads.
