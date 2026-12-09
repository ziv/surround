# Research Proposal: A Sonar-Based Secondary Travel Aid for People with Visual Impairment on an Unmodified Smartphone

Dec 9, 2026 · Ziv Perry and Claude (Anthropic) · [CC BY-SA 4.0](https://creativecommons.org/licenses/by-sa/4.0/)

## Summary

This research will establish, by measurement, how far an unmodified Android phone can serve as a secondary travel aid for people with visual impairment, using only its own loudspeaker and microphone as a sonar. The phone is held like a long cane, at about 45° to the ground, and reports through vibration.

- **The need.** The long cane does not protect the chest and head, and existing electronic aids are separate devices that few people use. A phone is already in the pocket.
- **The hard problem.** An obstacle returns an echo, but a drop-off returns nothing. An aid that stays silent in front of a staircase is dangerous, so this aid has three states, "obstacle", "ground confirmed" and "unknown", and no silent state that means safe.
- **What is new.** Obstacle detection by phone sonar has been published. Sensing the end of the floor with the phone's own loudspeaker and microphone, a fail-safe rule built on the loss of the ground echo, and evaluation as a secondary aid next to a cane were not found in the literature.
- **The band.** The target is a signal above 18 kHz that people do not hear. The audible band is the fallback, chosen by measurement if the hardware cannot deliver the higher one.
- **Where it stands.** A browser prototype on a Samsung Galaxy S21 ranges a wall within 1.6 cm over 0.1–0.9 m using 10–18 kHz chirps. Nothing has yet been measured for drop-offs, walking or the higher band.
- **How it is done.** A native Android app in Kotlin, with Rust for heavy algorithms, and experiments that all fit a home: a room, a corridor, a staircase, a kerb. No person approaches a real edge relying on the device.
- **What counts as success.** At minimum, a measured account of what phone sonar can and cannot sense, with open data. The target is a drop-off warning whose miss rate is bounded below 1%, and the stretch goal is a warning 1 m or more before the edge.

## Background and motivation

The long cane and the guide dog are the primary mobility aids of people with visual impairment. An electronic travel aid is a secondary aid: it is used together with a primary aid, never instead of it ([Penrod et al., 2009](https://doi.org/10.21307/ijom-2009-003); [Deverell et al., 2023](https://doi.org/10.1177/02646196211019070)).

### What the primary aids leave uncovered

The cane sweeps the ground, so it does not protect the upper body. In a survey of 307 people, 13% reported a head-level accident at least once a month, and only 2% of the blind respondents had never had one. Of these accidents 23% had medical consequences and 86% happened outdoors, mostly on branches ([Manduchi and Kurniawan, 2011](https://tr.soe.ucsc.edu/sites/default/files/technical-reports/UCSC-SOE-10-24.pdf)).

Drop-offs are the cane's own territory, and it handles deep ones well but not perfectly. With 17 legally blind adults and drop-offs of 2.5–17.8 cm, overall detection was 77–79% with the constant-contact technique and 63% with two-point touch. For drops of 12.7–17.8 cm it was 99.3% and 96.3% ([Kim, Wall Emerson and Curtis, 2010](https://doi.org/10.1177/0018720810374196)).

### Why existing secondary aids are rarely used

Secondary aids that sense obstacles with ultrasound have been sold for years: the Miniguide, the UltraCane, the K-Sonar and the BuzzClip. Each is a separate device to buy, charge and carry; the BuzzClip was reviewed at 249 US dollars in 2017 ([Ingber, 2017](https://www.afb.org/aw/18/3/15228)).

Uptake is low. Among 50 orientation and mobility clients in Australia, 10% used a handheld sonar, and 28% owned travel devices or apps that they did not use ([Deverell et al., 2023](https://doi.org/10.1177/02646196211019070)). A review of wearable travel aids names the recurring causes: cost, bulk, stigma, learning effort, and audio feedback that masks the sounds of the environment ([Hersh, 2022](https://doi.org/10.3390/s22145454)).

None of these aids is meant to sense drop-offs. The maker of the Miniguide states that it is only a secondary aid and that it cannot detect them ([GDP Research](http://www.gdp-research.com.au/minig_1.htm)).

### Why a phone

A smartphone is already in the user's pocket, with a loudspeaker, microphones, motion sensors and a vibration motor. An aid that needs nothing else removes the cost, the extra device and most of the stigma. The open questions are whether its acoustics are good enough, and whether it can be made honest about what it cannot see.

One warning from the literature shapes the design. In a study with cane users, extra alerts slowed walking from 0.54 to 0.50 m/s without reducing collisions ([Skovfoged et al., 2022](https://doi.org/10.1145/3546727)). An aid that warns too often costs the user more than it gives.

## Problem statement

The aid has to warn about two kinds of hazard, and only one of them returns an echo. An ordinary obstacle adds a new echo. A drop-off (descending stairs, a kerb, a platform edge, a hole) adds nothing: it removes the floor.

| Hazard | Examples | What the sonar should see | What covers it today |
| --- | --- | --- | --- |
| Obstacle at foot level | Ascending step, box, low bollard | A new near echo | The long cane |
| Obstacle at body level | Wall, pole, person, door | A new near echo | The long cane, partly |
| Obstacle at chest and head level | Branch, sign, shelf, open cabinet door, lorry tail-lift | A new near echo | Nothing: the cane does not reach there |
| Drop-off | Descending stairs, kerb, platform edge, hole | The floor echo disappears or moves away | The long cane |

### Silence from the device is not evidence of a clear path

A detector that waits for an echo stays silent in front of a hole, and the user reads silence as "clear". This is the most dangerous failure of such an aid, so it sets the basic requirement of the research:

1. **Three states, not two.** The device reports "obstacle", "ground confirmed" or "unknown". No state exists in which silence means safe.
2. **Positive confirmation of the ground.** "Ground confirmed" is reported only while the floor echo is actually measured where it is expected.
3. **Failures fall towards the warning.** Loss of the floor echo, loud noise, microphone saturation or an unrecognised grip all lead to "unknown", never to "clear".

The price of this requirement is false alarms. The false-alarm rate is therefore a central metric of the study, next to the miss rate.

### The physical difficulty

The preliminary measurements show that a wall behaves like a mirror. If a smooth floor does the same, it returns sound only from the point directly below the phone. The floor ahead of the user is then invisible, and so is its absence.

The open question of this research is therefore not "can a phone measure distance" but "from how far away can a phone tell that the floor ends". Three physical mechanisms could answer it; they are described under the proposed approach.

## Related work

Detecting obstacles ahead with a phone's own loudspeaker and microphone has been demonstrated several times and is not claimed here as new. What the literature search did not find is drop-off sensing by the same means, a rule that treats loss of the ground echo as the alarm, or any evaluation of phone sonar as a secondary aid next to a cane.

### Dedicated ultrasonic travel aids

| Aid | Form | Range | Feedback |
| --- | --- | --- | --- |
| [Miniguide](http://www.gdp-research.com.au/minig_1.htm) | Handheld | Modes from 0.5 to 8 m | Vibration |
| [UltraCane](https://www.leeds.ac.uk/dir-record/profiles/14984/) | Built into a cane | 2 m or 4 m ahead, and upward | Vibration in the handle |
| [BuzzClip](https://www.afb.org/aw/18/3/15228) | Clip-on, waist to head | 1 m or 2 m | Vibration |
| K-Sonar ([Penrod et al., 2009](https://doi.org/10.21307/ijom-2009-003)) | Mounted on a cane | About 2 m and 5 m | Audio |

Used with a cane, such aids help: four of five blind adults found more obstacles with a cane plus a Miniguide or K-Sonar than with the cane alone ([Penrod et al., 2009](https://doi.org/10.21307/ijom-2009-003)). They also cost attention. In a comparison with seven cane users, secondary aids extended the detection range but added processing time and hesitations ([Jin et al., 2026](https://doi.org/10.1177/02646196241285098)). Broader surveys are [Dakopoulos and Bourbakis (2010)](https://doi.org/10.1109/TSMCC.2009.2021255), [Hersh (2022)](https://doi.org/10.3390/s22145454) and [Xu et al. (2023)](https://doi.org/10.1109/ACCESS.2023.3285396).

### Sonar with the phone's own loudspeaker and microphone

| System | Signal | Result reported | Treatment of the ground echo |
| --- | --- | --- | --- |
| BumpAlert ([Tung and Shin, 2018](https://doi.org/10.1109/TMC.2017.2764909)) | Audible 11 kHz bursts, plus the rear camera | Over 95% accuracy and under 2% false positives at 2–4 m; 22 kHz was too weak at that range on a Galaxy S4 and S5 | Used only to estimate the height of the phone |
| ObstacleWatch ([Wang et al., 2018](https://doi.org/10.1145/3287072)) | 18–23 kHz chirps of 50 ms, two microphones | 91–95% true positives with an alert at 3 m; range error about 2 cm | Filtered out |
| ObsSense ([Dissanayake, Maekawa and Hara, 2023](https://doi.org/10.1109/PERCOM56429.2023.10099353)) | 18–21 kHz sweeps plus tones | Range to 5.4 m; mean error 20.6 cm in distance and 0.19 m/s in relative velocity | Not addressed |
| ObstaDetect ([Li et al., 2022](https://doi.org/10.1109/iSCI57775.2022.00010)) | Phone ultrasound with a neural network | 96% accuracy; aimed at visually impaired users | Not stated in the abstract |

These systems target distracted sighted pedestrians or stop at classification accuracy. None reports a trial with blind participants, and none senses drop-offs. Their results also set expectations for this study: near-ultrasound worked on some phones and was too weak on others, and joint estimation of distance and closing speed has been shown.

### What phone hardware is known to allow

Published measurements bound what to expect from the band study, although none was found for the Galaxy S21.

- **Ranging accuracy.** With audible 8–16 kHz chirps, a phone ranged a plain wall at 0.5–4 m with errors of 1–2 cm at the 80th percentile ([Zhou et al., 2017](https://zhoubinwy.github.io/pdf/batmapper.pdf)). This matches the preliminary results below.
- **The near-ultrasound band.** Android defines near-ultrasound as 18.5–20 kHz and only recommends that devices support it. Where a device declares support, the microphone response must be no more than 15 dB below its response at 2 kHz, and the loudspeaker response no more than 40 dB below ([Android CDD, section 7.8.3](https://android.googlesource.com/platform/compatibility/cdd/+/refs/heads/main/7_hardware-compatibility/7_8_audio.md)).
- **Device differences.** Android phone microphones were found reasonably flat up to 21.2 kHz ([Hromadova, Brida and Machaj, 2023](https://doi.org/10.3390/s23187852)), while 18–20 kHz responses differed widely across 11 phones ([Mao et al., 2020](https://par.nsf.gov/servlets/purl/10253874)).
- **Audible leakage.** Signals at 18–22 kHz played at 80% volume leaked audible sound on most of 30 tested devices, mainly through amplifier non-linearity; chirps leaked least ([Li et al., 2022](https://doi.org/10.1145/3495243.3560527)). Short fades of a few milliseconds remove the clicks at the start and end of a signal ([Lazik and Rowe, 2012](https://users.ece.cmu.edu/~agr/resources/publications/p99-lazik.pdf)).

### Drop-off detection

Electronic drop-off detectors exist, and all of them add hardware.

- A downward infrared sensor on a cane ranges the ground and alarms when the distance exceeds a threshold. Its false alarms came from reflective floors, lighting, tilt and slopes, and it missed small drop-offs ([Pyun et al., 2013](https://doi.org/10.1109/ICORR.2013.6650358)).
- Four laser beams aimed 1.15–2.1 m ahead gave 1.15–2.1 s of anticipation at 1 m/s, against at most 0.9 s with the cane, in a test with four participants ([Berthe et al., 2026](https://doi.org/10.3390/s26082396)).
- Stereo depth cameras have been used to detect descending stairs ([Cloix et al., 2016](https://doi.org/10.1186/s13640-016-0133-6)).
- An ultrasonic sensor added to a phone has been used to detect abrupt changes in ground distance for distracted walkers ([Wen, Cao and Liu, 2015](https://doi.org/10.1109/PERCOM.2015.7146516)).

### The gap

1. No work was found that senses drop-offs with a phone's built-in loudspeaker and microphone. Prior phone sonars discard the ground echo as clutter.
2. No work was found that states a fail-safe rule in which the loss of the ground return is itself the alarm.
3. No phone sonar has been designed or evaluated as a secondary aid used alongside a long cane.

## Preliminary results

A prototype that runs as a web page on one phone measures the distance to a wall with an error of at most 1.6 cm over 0.1–0.9 m, with no added hardware. The data set is small: 10 measurements against one wall, 16 pings each, three of them with the phone tilted 31°–36°.

| Component | Value |
| --- | --- |
| Phone | Samsung Galaxy S21 (SM-G991B), Android 15, Chrome |
| Sample rate | 48 kHz |
| Signal | Linear chirp, 10–18 kHz, 30 ms, Hann envelope |
| Ping rate | 11.7 pings per second (4096-sample period) |
| Transmitter and receiver | Bottom loudspeaker; the browser's default microphone |
| Processing | Matched filter, normalised to the direct speaker-to-microphone path |

What was measured:

- **Range.** In the seven perpendicular measurements the error was 0.1–1.6 cm.
- **Level.** The wall echo is about −28 dB relative to the direct path at 1 m and falls as 1/r (±1 dB). That is the behaviour of a mirror, not of a diffuse scatterer.
- **Directivity.** The phone measures the shortest distance to the wall, not the distance along its own axis. Tilting it by about 35° costs only 0–4 dB, so the beam is very wide.
- **Self-echoes.** The first 25 cm contain fixed echoes from the phone body and the hand. They are stable within ±2 dB, so they can be learned and subtracted.
- **Noise.** The noise floor is about −60 dB relative to the direct path, in a quiet room.
- **Floor.** The floor echo appears at about 1.2 m, the height of the hand.
- **Detector.** A "nearest clear echo" detector found the wall in all 160 pings. In the three tilted measurements its error against the perpendicular distance was 2–8 cm.

The 1/r law and the noise floor together predict that a large wall is detectable out to about 12 m. This is an extrapolation, not a measurement.

Not measured yet: a second phone, the 18–24 kHz band, distances beyond 0.9 m, open space with no wall, walking, ambient noise, obstacles other than a wall, and any kind of drop-off.

## Research questions and hypotheses

The study asks seven questions. Each hypothesis is stated so that a specific experiment in the research plan can refute it.

|  | Question | Hypothesis | Refuted if |
| --- | --- | --- | --- |
| RQ1 | Which band can an unmodified Android phone emit and capture well enough for ranging, and is any of it inaudible? | On the Galaxy S21 a band at least 3 kHz wide above 18 kHz gives a wall echo at 1 m that is 25 dB or more above the noise | No band above 18 kHz passes on any audio source or sample rate |
| RQ2 | At what range are everyday obstacles detected while walking, including those at chest and head level? | A wall, a person and an 11 cm pole are detected at 2 m or more in at least 95% of walking approaches | Detection falls below 95% at 2 m on held-out runs |
| RQ3 | Can the aid stay quiet about surfaces the user walks past? | Alerting on time to contact, from the closing speed, gives at most one false alarm in five minutes in open space and removes the alarms from a wall passed at 0.6 m | Alarms persist while passing a wall, or obstacles ahead are missed once the filter is on |
| RQ4 | Can the floor be positively confirmed during normal walking? | On hard floors the floor echo is tracked for at least 90% of walking time | "Ground confirmed" holds for less than 90% of the time on flat ground |
| RQ5 | From what distance, and on which surfaces, can the end of the floor be sensed? | (a) The floor echo below the phone reveals a drop of 10 cm or more on every hard surface. (b) On at least one common outdoor surface, ground backscatter or edge diffraction gives a warning 1 m or more before the edge | (a) The jump is not resolved. (b) The drop-off and the flat control are indistinguishable beyond 0.5 m on all surfaces |
| RQ6 | Can a walking person act on the haptic signal in time? | The distance a person travels between the alarm and standstill is shorter than the device's warning distance | The 95th percentile of the stopping distance exceeds the 5th percentile of the warning distance |
| RQ7 | What do noise, grip, the phone's own vibration and a different phone model cost? | No hypothesis: the losses are measured and reported | Not applicable |

RQ5(b) is the high-risk hypothesis. If it is refuted, the result is still a contribution: a measured physical limit on what phone sonar can promise a blind pedestrian, and a design that reports "unknown" instead of staying silent.

## Proposed approach

The phone works as an active sonar: the built-in loudspeaker emits chirps, the built-in microphone records the echoes, and a matched filter turns them into a profile of level against range. Two detectors run on that profile in parallel, one for obstacles and one for the floor, and a single state machine decides what the user feels.

### Standard posture

The user holds the phone the way a long cane is held: the arm extended forward, the phone at about 45° to the ground, and the loudspeaker end pointing forward and down. This posture is the working assumption of the whole study.

It sends sound both down and ahead with one loudspeaker. The floor below the phone and the horizontal path ahead each lie about 45° off the loudspeaker axis, and the axis itself meets the floor about one hand-height ahead of the hand. The preliminary measurements, with a loss of 0–4 dB at 35° off axis, suggest that the beam is wide enough to cover all three directions at once. The beam pattern experiment confirms or refutes that.

### The frequency band is chosen per device, by measurement

The goal is a signal people cannot hear; the audible band is the fallback when a device cannot deliver that. On first run the phone characterises itself: it sweeps the spectrum, measures the speaker-to-microphone response and the signal-to-noise ratio of a wall echo, and picks the highest band that passes a threshold.

| Band | Bandwidth B | Echo separation (c/2B) | Audible to people |
| --- | --- | --- | --- |
| 20–24 kHz | 4 kHz | 4.3 cm | No |
| 18–22 kHz | 4 kHz | 4.3 cm | To some children and young adults |
| 14–20 kHz | 6 kHz | 2.9 cm | Yes, mainly to the young |
| 10–18 kHz (the prototype) | 8 kHz | 2.1 cm | Yes |

The research platform is Android, and the aid is a native app written in Kotlin. A native app controls the whole audio path: the sample rate, the microphone, the audio source and the system's own processing, none of which a browser exposes. Stock Android gives apps capture at 48 kHz, which caps the signal at 24 kHz; published work reached higher rates only by changing kernel drivers ([Cao et al., 2023](https://doi.org/10.1145/3570361.3613270)). Algorithms that outgrow Kotlin are written in Rust and shared between the app and the offline analysis.

### Obstacle detector

The detector looks for the nearest clear echo, not the strongest one. Its threshold depends on range: it is derived from the reflection law measured against a wall, from the noise floor, and from the self-echoes that the phone learns during use. The existing version works out to 1 m; the research extends it to 3–4 m and to obstacles that are not walls. Because the beam is wide, the nearest echo is often a surface the user is walking past. The detector therefore estimates the closing speed from pairs of upward and downward chirps and alerts on time to contact, not on distance alone.

### Floor tracking and drop-off detection

Three physical mechanisms can reveal that the floor ends. They differ in the warning distance they give and in the surfaces they work on, and the study measures each one separately.

| Mechanism | What is measured | Expected warning distance | Depends on the surface |
| --- | --- | --- | --- |
| Floor echo from directly below the phone | The range to the floor jumps by the height of the step | The reach of the extended arm: 0.4–0.6 m ahead of the toes | No: works on a smooth floor too |
| Backscatter from the ground ahead | The faint, continuous ground return is cut off where the ground ends | 1–2 m, if the backscatter is strong enough | Yes: needs a surface that is rough relative to the wavelength (17–34 mm) |
| Diffraction from the step edge | A weak echo from the edge itself; a staircase gives a periodic series of them | 1–2 m, if the echo clears the noise | Partly: depends on the shape of the edge |

![Side view at a step edge: the three ways the phone can sense that the floor ends](figures/dropoff-mechanisms.svg)

The first mechanism is guaranteed by physics but gives a short warning. The other two give a longer warning, but their echoes are tens of dB weaker than a wall echo; that figure is our rough estimate and has not been measured. The phone's motion sensors complete the picture: they give the grip angle, the step rhythm and the walking speed, from which the available warning time follows.

How short that warning is can be estimated. Cane users walk at about 0.82 m/s ([Emerson et al., 2019](https://doi.org/10.1177/0145482X19854928)), and the mean reaction time to a haptic alert in one small study was 410 ms ([Pyun et al., 2013](https://doi.org/10.1109/ICORR.2013.6650358)). At that speed the user travels 0.34 m before starting to stop, out of the 0.4–0.6 m that the first mechanism provides. Whether the remainder is enough is measured in this study, not assumed.

### State machine and feedback

Feedback is haptic, so that it does not mask the environmental sounds the user relies on.

| State | Condition | Feedback |
| --- | --- | --- |
| Obstacle | A clear echo that is closing in and is nearer than the alert distance | Pulses that speed up as the obstacle gets closer |
| Ground confirmed | The floor echo is measured where expected and there is no obstacle | One faint pulse every few seconds, as a sign that the device is alive |
| Unknown | The floor echo is lost or has moved away, loud noise, saturation, or an unrecognised grip | A separate, continuous vibration pattern |

The faint pulse in the "ground confirmed" state is a design decision that the study tests. It guarantees that a crashed device cannot be mistaken for a clear path, at the cost of a constant vibration.

### Open measurement infrastructure

Every experiment stores the raw profile of every ping together with the motion-sensor data. The same processing code runs on the phone and on a computer over the recordings, so each new algorithm is re-tested on all data collected so far, and the data and code are published with the paper.

## Expected contributions and success criteria

The study is designed so that it produces a publishable result whether or not long-range drop-off sensing turns out to be possible.

### Contributions

1. **A measured account of the sonar band of commodity Android phones.** Speaker-to-microphone response, echo signal-to-noise ratio, audibility and emitted level against frequency, with the raw data.
2. **An open, reproducible baseline for phone-sonar obstacle detection.** Obstacle detection by phone sonar is established. This study reproduces it on current hardware with public code and data, and adds self-echo learning and alerting on time to contact.
3. **A quantitative study of drop-off sensing with phone sonar.** Three physical mechanisms, each measured separately on real floors, stairs and kerbs, with the warning distance each one gives. The literature search found no earlier study of this.
4. **A fail-safe feedback design.** Three states with positive confirmation of the ground, and the measured price of that design in false alarms.
5. **An open data set and toolchain.** Raw recordings with ground truth, the Android app and the offline analysis code.

### Success levels

| Level | What is shown | Enough for |
| --- | --- | --- |
| Minimum | Contributions 1 and 2 on one phone, and the measured limits of drop-off sensing | A technical report on arXiv |
| Target | In addition: a drop-off warning from the floor echo below the phone with a miss rate bounded below 1%, a second phone model, and the home pilot of the human response | A full paper |
| Stretch | In addition: a drop-off warning 1 m or more before the edge on outdoor surfaces, operation in an inaudible band, and a supervised study with cane users | A paper with a claim about real-world use |

## Safety, ethics and limitations

The aid is a secondary aid and is never to be used without a cane or a guide dog. The study is designed so that no participant approaches a real drop-off and nobody is exposed to sound above the public limit.

### Sound exposure

The reference limit for the general public is 70 dB SPL in the third-octave band centred on 20 kHz, which spans about 17.8–22.4 kHz. It comes from the 1984 interim guidelines of IRPA/INIRC, which a [2024 ICNIRP statement](https://doi.org/10.1097/HP.0000000000001800) reviewed and found to rest on limited evidence, without revising them. [Health Canada's Safety Code 24](https://www.canada.ca/en/health-canada/services/environmental-workplace-health/reports-publications/radiation/guidelines-safe-use-ultrasound-part-industrial-commercial-applications-safety-code-24.html) sets 75 dB for the 16 and 20 kHz bands.

A phone can exceed these levels close to its loudspeaker: 82 dB was measured for a Samsung S10 at full volume in 18–22 kHz, at an unstated distance ([Xu et al., 2021](https://arxiv.org/abs/2102.10908)). The operating level is therefore measured with a calibrated microphone at the user's ear position and capped in software.

Reported effects of very-high-frequency sound in public places include headache, nausea, dizziness and tinnitus, although causation has not been demonstrated ([Leighton, 2016](https://doi.org/10.1098/rspa.2015.0624)). At moderate levels the symptoms appear when the sound is heard ([ICNIRP, 2024](https://doi.org/10.1097/HP.0000000000001800)), so audibility is the practical criterion.

### Who can hear the signal

No candidate band is inaudible to everyone. The share of ears that respond falls steeply with frequency and age ([Wang et al., 2021](https://doi.org/10.1186/s40463-021-00534-w)):

| Age | 12.5 kHz | 16 kHz | 18 kHz | 20 kHz |
| --- | --- | --- | --- | --- |
| 21–30 | 100% | 100% | 78% | 52% |
| 31–40 | 100% | 64% | 20% | 8% |
| 41–50 | 93% | 39% | 2% | 2% |
| 51–60 | 82% | 31% | 3% | 0% |
| 61–70 | 74% | 16% | 0% | 0% |

The prototype band of 10–18 kHz is audible to most people under 40. A band above 18 kHz is still audible to many people in their twenties and to children.

Dogs hear up to 41–47 kHz ([Mason and Lewis, 2024](https://doi.org/10.1111/joa.14049), citing Heffner, 1983), so a guide dog hears every candidate band. In one study guide dogs exposed to 17.5 kHz at 63 dB and to 16.8 kHz at 74 and 88 dB heard the devices and showed no adverse behaviour ([Moxon, Allison and England, 2010](https://doi.org/10.21307/ijom-2010-003)). No guidance specific to travel aids was found, so the study addresses cane users first.

### Over-reliance

The most serious risk is that a user trusts the aid for something it cannot sense. Three measures address it.

- The aid has no silent state that means safe, and it reports "unknown" whenever it cannot confirm the ground.
- The paper and the app claim drop-off sensing only where the measured warning distance exceeds the measured stopping distance.
- All instructions state that the aid supplements the cane and does not replace any part of cane technique.

The literature gives reason for caution. The authors of a smart-wheelchair system, after testing an infrared rangefinder for drop-off detection, stated their belief that sonar and infrared rangefinders are fundamentally limited for a drop-off detector that is robust across floor surfaces and affordable (Simpson et al., 2004).

A second study points the same way. With a hand-held infrared device aimed at the ground and no cane, 19 blind and 10 blindfolded participants collided with 68–80% of the steps they encountered. The authors concluded that the downward sensor did not reliably detect obstacles on the ground, and that the device can serve only as a secondary aid ([Bleau et al., 2021](https://doi.org/10.3390/s21082700)).

### Participants and privacy

- The home stage uses informed adult volunteers, a spotter within arm's reach for every blindfolded walk, soft obstacles only, and no real edges.
- Blindfolded sighted volunteers are poor substitutes for blind travellers ([dos Santos et al., 2021](https://doi.org/10.1007/s10209-020-00712-z)). In one comparison they took 305 s where early-blind participants took 155 s, and avoided 68% of the obstacles they detected against 86% ([Bleau et al., 2021](https://doi.org/10.3390/s21082700)). Claims about usability therefore wait for a supervised study with cane users, under ethics approval.
- The app records from the microphone. Recordings made while walking or outdoors are high-pass filtered above the speech band before they are stored, so no conversation is kept or published.

### Limitations

- The study starts with one phone model, and results on other models may differ.
- All tests are at home scale: no crowds, traffic, rain or public transport.
- The beam is very wide, so the aid reports that something is near, not where it is.
- Thin, soft or sound-absorbing objects may return too little sound to be detected.
- On smooth floors drop-off sensing may be limited to the reach of the arm.
- The first paper may contain no data from people with visual impairment, and must then say so plainly.

## Deliverables and publication

The research produces four things, in this order: a research plan, an Android app with its analysis tools, a public data set, and a paper on arXiv.

| Deliverable | Content |
| --- | --- |
| Research plan | Experiments, equipment, test sites, metrics and decision gates: [research-plan.md](research-plan.md) |
| Software | A native Android app in Kotlin; a processing core shared with a command-line analysis tool; Rust for algorithms that need it |
| Data set | Raw recordings with motion data, ground truth and metadata for every experiment, including the failed conditions |
| Paper | English, on arXiv, with the data and code linked from it |

Candidate arXiv categories are eess.AS (audio and speech processing), eess.SP (signal processing), cs.SD (sound) and cs.HC (human-computer interaction). The primary category follows the leading result: signal processing if the sensing limits lead, human-computer interaction if the feedback design and the human response lead.

The code is released under the GNU General Public License, version 3. The documents, the figures and the data are released under Creative Commons Attribution-ShareAlike 4.0.

The research is joint work by Ziv Perry and Claude, an AI model made by Anthropic. Ziv leads the research and is responsible for it, and makes the measurements. Claude reviews the literature, drafts the documents, and writes the software and the analyses. arXiv does not accept an AI model as a listed author, so the paper lists its human authors, and a contribution statement says what Claude did and with which model versions.

Open questions for the authors:

- Whether a first-time submitter among the authors needs an arXiv endorsement in the chosen category.
- Whether to seek an orientation and mobility professional or an organisation of blind people as an advisor before the paper is written, not after.

## References

Every source below was opened during the literature search of 8 December 2026, at least at the level of its abstract or publisher record. Titles and page numbers are re-checked against the publisher pages when the paper's bibliography is built.

### Mobility aids and their users

- Penrod, Simmons, Bauder and Lee (2009). A comparison of selected secondary electronic travel aids with a primary mobility system. *International Journal of Orientation & Mobility* 2(1):27–41. [doi:10.21307/ijom-2009-003](https://doi.org/10.21307/ijom-2009-003)
- Deverell et al. (2023). Self-reported use of technology by orientation and mobility clients in Australia and Malaysia. *British Journal of Visual Impairment* 41(1):33–48. [doi:10.1177/02646196211019070](https://doi.org/10.1177/02646196211019070)
- Manduchi and Kurniawan (2011). Mobility-related accidents experienced by people with visual impairment. *Insight: Research and Practice in Visual Impairment and Blindness* 4(2):44–54. Read as [technical report UCSC-SOE-10-24](https://tr.soe.ucsc.edu/sites/default/files/technical-reports/UCSC-SOE-10-24.pdf)
- Kim, Wall Emerson and Curtis (2010). Ergonomic factors related to drop-off detection with the long cane. *Human Factors* 52(3):456–465. [doi:10.1177/0018720810374196](https://doi.org/10.1177/0018720810374196)
- Emerson et al. (2019). Biomechanics of long cane use. *Journal of Visual Impairment & Blindness* 113(3):235–247. [doi:10.1177/0145482X19854928](https://doi.org/10.1177/0145482X19854928)
- Hersh (2022). Wearable travel aids for blind and partially sighted people. *Sensors* 22(14):5454. [doi:10.3390/s22145454](https://doi.org/10.3390/s22145454)
- Dakopoulos and Bourbakis (2010). Wearable obstacle avoidance electronic travel aids for blind: a survey. *IEEE Transactions on Systems, Man, and Cybernetics, Part C* 40(1):25–35. [doi:10.1109/TSMCC.2009.2021255](https://doi.org/10.1109/TSMCC.2009.2021255)
- Xu et al. (2023). Systematic review of wearable obstacle avoidance electronic travel aids. *IEEE Access* 11:66587–66613. [doi:10.1109/ACCESS.2023.3285396](https://doi.org/10.1109/ACCESS.2023.3285396)
- Jin et al. (2026). Functional performance comparison of long cane and secondary electronic travel aids. *British Journal of Visual Impairment* 44(2):253–271. [doi:10.1177/02646196241285098](https://doi.org/10.1177/02646196241285098)
- Skovfoged et al. (2022). The Cost of Knowing. *Proceedings of the ACM on Human-Computer Interaction* 6(MHCI):192. [doi:10.1145/3546727](https://doi.org/10.1145/3546727)
- dos Santos et al. (2021). *Universal Access in the Information Society* 20(1):93–103. [doi:10.1007/s10209-020-00712-z](https://doi.org/10.1007/s10209-020-00712-z)
- Ingber (2017). Review of the BuzzClip. *AccessWorld* 18(3). [afb.org/aw/18/3/15228](https://www.afb.org/aw/18/3/15228)
- GDP Research. Miniguide product page. [gdp-research.com.au/minig\_1.htm](http://www.gdp-research.com.au/minig_1.htm)
- University of Leeds. UltraCane profile. [leeds.ac.uk/dir-record/profiles/14984](https://www.leeds.ac.uk/dir-record/profiles/14984/)

### Acoustic sensing on phones

- Tung and Shin (2018). Use of phone sensors to enhance distracted pedestrians' safety. *IEEE Transactions on Mobile Computing* 17(6). [doi:10.1109/TMC.2017.2764909](https://doi.org/10.1109/TMC.2017.2764909)
- Wang, Tan, Zhang and Yang (2018). ObstacleWatch. *Proceedings of the ACM on Interactive, Mobile, Wearable and Ubiquitous Technologies* 2(4):194. [doi:10.1145/3287072](https://doi.org/10.1145/3287072)
- Dissanayake, Maekawa and Hara (2023). Joint estimation of distance and relative velocity of obstacles via smartphone active sound sensing. *IEEE PerCom*. [doi:10.1109/PERCOM56429.2023.10099353](https://doi.org/10.1109/PERCOM56429.2023.10099353)
- Li, Zhang, Wang and Wang (2022). ObstaDetect. *IEEE iSCI*. [doi:10.1109/iSCI57775.2022.00010](https://doi.org/10.1109/iSCI57775.2022.00010)
- Zhou, Elbadry, Gao and Ye (2017). BatMapper. *MobiSys 2017*, 42–55. [Author copy](https://zhoubinwy.github.io/pdf/batmapper.pdf)
- Mao, Sun, Wang and Qiu (2020). DeepRange. *Proceedings of the ACM on Interactive, Mobile, Wearable and Ubiquitous Technologies* 4(4):143. [Public copy](https://par.nsf.gov/servlets/purl/10253874)
- Hromadova, Brida and Machaj (2023). Design of acoustic signal for positioning of smart devices. *Sensors* 23(18):7852. [doi:10.3390/s23187852](https://doi.org/10.3390/s23187852)
- Li, Cao, Lee and Xiong (2022). Experience: practical problems for acoustic sensing. *MobiCom 2022*. [doi:10.1145/3495243.3560527](https://doi.org/10.1145/3495243.3560527)
- Lazik and Rowe (2012). Indoor pseudo-ranging of mobile devices using ultrasonic chirps. *SenSys 2012*. [Author copy](https://users.ece.cmu.edu/~agr/resources/publications/p99-lazik.pdf)
- Cao, Li, Lee and Xiong (2023). PowerPhone. *MobiCom 2023*. [doi:10.1145/3570361.3613270](https://doi.org/10.1145/3570361.3613270)
- Android Compatibility Definition Document, section 7.8.3, near-ultrasound. [android.googlesource.com](https://android.googlesource.com/platform/compatibility/cdd/+/refs/heads/main/7_hardware-compatibility/7_8_audio.md)

### Drop-off detection

- Pyun et al. (2013). Advanced Augmented White Cane with obstacle height and distance feedback. *IEEE ICORR*. [doi:10.1109/ICORR.2013.6650358](https://doi.org/10.1109/ICORR.2013.6650358)
- Berthe et al. (2026). Multi-point laser detection device for ground hazards in blind mobility. *Sensors* 26(8):2396. [doi:10.3390/s26082396](https://doi.org/10.3390/s26082396)
- Cloix et al. (2016). Low-power depth-based descending stair detection. *EURASIP Journal on Image and Video Processing* 2016:33. [doi:10.1186/s13640-016-0133-6](https://doi.org/10.1186/s13640-016-0133-6)
- Wen, Cao and Liu (2015). We help you watch your steps. *IEEE PerCom*, 105–113. [doi:10.1109/PERCOM.2015.7146516](https://doi.org/10.1109/PERCOM.2015.7146516)
- Bleau, Paré, Djerourou, Chebat, Kupers and Ptito (2021). Blindness and the reliability of downwards sensors to avoid obstacles: a study with the EyeCane. *Sensors* 21(8):2700. [doi:10.3390/s21082700](https://doi.org/10.3390/s21082700)
- Simpson, LoPresti, Hayashi, Nourbakhsh and Miller (2004). The Smart Wheelchair Component System. *Journal of Rehabilitation Research & Development* 41(3B):429–442.

### Sound exposure and hearing

- ICNIRP (2024). Validity of the 1984 interim guidelines on airborne ultrasound and gaps in the current knowledge. *Health Physics* 127(2):326–347. [doi:10.1097/HP.0000000000001800](https://doi.org/10.1097/HP.0000000000001800)
- Health Canada (1991). Guidelines for the safe use of ultrasound, Part II: industrial and commercial applications, Safety Code 24. [canada.ca](https://www.canada.ca/en/health-canada/services/environmental-workplace-health/reports-publications/radiation/guidelines-safe-use-ultrasound-part-industrial-commercial-applications-safety-code-24.html)
- Leighton (2016). Are some people suffering as a result of increasing mass exposure of the public to ultrasound in air? *Proceedings of the Royal Society A* 472:20150624. [doi:10.1098/rspa.2015.0624](https://doi.org/10.1098/rspa.2015.0624)
- Wang et al. (2021). *Journal of Otolaryngology – Head & Neck Surgery* 50:52. [doi:10.1186/s40463-021-00534-w](https://doi.org/10.1186/s40463-021-00534-w)
- Xu et al. (2021). InaudibleKey. [arXiv:2102.10908](https://arxiv.org/abs/2102.10908)
- Mason and Lewis (2024). *Journal of Anatomy* 245(2):324–338. [doi:10.1111/joa.14049](https://doi.org/10.1111/joa.14049)
- Moxon, Allison and England (2010). *Vision Rehabilitation International* 3(1):27–37. [doi:10.21307/ijom-2010-003](https://doi.org/10.21307/ijom-2010-003)
