# Test Rig: A Motorised Trolley That Carries the Phone

Dec 10, 2026 · Ziv Perry and Claude (Anthropic) · [CC BY-SA 4.0](https://creativecommons.org/licenses/by-sa/4.0/)

This document describes a simple machine for the experiments of the [research plan](research-plan.md): a wooden trolley that drives towards a wall and back, carries the phone on an arm, and is run from the computer. Nothing is built or bought yet. The main choices were settled between the two authors on 10 December 2026; what still has to be checked is marked where it belongs.

## Why a rig

The experiments need many repetitions. Gate G0 alone is seven distances; the walking approaches of E2.4 are four targets at two paces, ten runs each. Done by hand this is slow and tiring, and a person never repeats a run exactly.

A rig changes three things:

- **It repeats.** The same run can be made fifty times, and a run from last week can be made again after the software changes.
- **It knows where the phone is.** The distance to the wall is read from a printed scale on the floor, not off a tape for every recording.
- **It runs without a person.** The computer starts the trolley and the phone, collects the recordings and analyses them. Claude can run a whole series and report the result.

The research plan already uses a tripod for the static experiments and a pushed trolley with a boom for E3.7. This rig is the motorised version of both.

The rig does not replace a hand. The grip experiments (E4.3), the hand-held walks and the user evaluation stay as they are. Each main result from the rig is checked against a few hand-held recordings.

The rig runs indoors only, on a lane of at most 3 m. The outdoor experiments stay on the tripod and in the hand.

## What it must do

| Need | Target | Reason |
| --- | --- | --- |
| Drive straight, forward and back | Up to 3 m of travel, indoors, at 0.1 to 1.2 m/s | The plan uses 0.5, 0.8 and 1.2 m/s; cane users walk at about 0.8 m/s. No lane in the building is longer than 3 m |
| Stop at a known distance from the wall | Known within 2 mm | Gate G0 allows 2 cm of error, and the truth should be ten times better than that |
| Hold the phone as a hand does | At the hand height and reach of an average adult, not of one person: 1.0 m and 0.45 m to start with, both adjustable. Tilted 45° down, or level for Gate G0 | The standard posture of the study |
| Move the phone as a walking hand does | A little up and down and a little side to side, tied to the distance travelled; switched on and off from the computer | A walking hand is never still, and the sonar has to work in spite of it |
| Be run from the computer | Over Wi-Fi; one command runs a whole series | Dozens of runs without anyone in the room |
| Stay out of the measurement | No echo and no noise from the rig that the sonar can see | Otherwise the rig measures itself |
| Be simple | Wood, bent aluminium strip, wire, screws and bought motors; no gears, belts, machined or 3D-printed parts | It is built at home with ordinary tools, and there is no 3D printer |

## The design

![The whole setup seen from above: the lane with the floor scale, the trolley, the home stop, the power supply, the camera and the computer](figures/test-rig-setup.svg)

The trolley drives along a lane of at most 3 m that ends at the wall. The floor scale lies along one side of the lane. The computer reaches the trolley and the phone over Wi-Fi, and a camera on a stand watches from the side.

![Side view of the trolley: base on four wheels, mast, arm on a pivot, phone at the tip, and a printed scale on the floor](figures/test-rig.svg)

| Part | How it is built |
| --- | --- |
| Base | A rectangle of wooden rods, about 60 × 45 cm, low to the floor |
| Drive | Two stepper motors at the rear, each screwed to the frame with a bracket bent from aluminium strip. A rubber wheel of about 10 cm sits directly on each motor shaft. No axle, no belt, no gears |
| Front wheels | Two free wheels that do not swivel, so the trolley keeps its line |
| Mast | A wooden rod of about 1.3 m at the front of the base, held by two diagonal braces. It has holes for the pivot every 10 cm from 0.8 to 1.2 m, so the hand height can be set |
| Pivot | Two bolts. A small wooden block turns on a vertical bolt at the top of the mast, which gives side to side. The arm turns on a horizontal bolt through the block, which gives up and down |
| Arm | A light wooden rod: 45 cm ahead of the pivot to the phone, 30 cm behind it to a counterweight of about half a kilogram. The arm is balanced, so the servos only steer it. The phone holder can be fixed anywhere along the arm, which sets the reach |
| Arm drive | Two hobby servos on the mast; both are at hand. Each moves the tail of the arm through a bent wire pushrod, as on a model aircraft: one up and down, one sideways |
| Phone holder | A tripod phone clamp on a bolt that sets the tilt. It grips the middle of the phone and leaves both ends free, because the loudspeaker and the microphones are at the ends |
| Floor scale | A strip of paper 10 cm wide, printed on a laser printer and taped flat to the floor with its zero against the wall. One track of fine bars, 2 mm black and 2 mm white, gives the resolution. A second track carries a numbered mark every 10 cm, which gives the absolute position. The strip lies to one side, inside the wheel track, so that it is not directly below the phone. An example is drawn under Ground truth |
| Scale reader | Three reflective infrared sensors under the base, of the kind used in line-following robots, 2–3 mm above the strip. Two read the fine bars 5 mm apart, which is one and a quarter periods; the third reads the numbered marks. They sit next to a wheel, so their height above the floor stays the same |
| Home switch | A microswitch at the rear. Every run starts with the trolley backed against a fixed stop on the floor, so each run has the same start |
| Feeler | A rod at the front with a second microswitch. It reaches 5 cm farther than the phone, touches the wall first and stops the motors |
| Click | A small piezo buzzer that clicks at the start and the end of a run, and a lamp that flashes with it. The click is heard in the recording and ties the rig's clock to the phone's. The flash does the same for the side camera |
| Controller | The ESP32. It has Wi-Fi built in, so no extra module is needed |
| Power | A mains power supply, which is at hand, feeds the rig through a light cable that trails behind it. The motors need 12 V at about 3 A; whether the supply gives that is still to be checked. A small converter makes 5 V for the ESP32 and the servos |

The rig stands for an average adult, not for one person. Its starting values are a hand height of 1.0 m and a reach of 0.45 m, inside the range that the research plan expects. They are to be replaced by figures from a published table of body measurements, which the paper then cites. The research plan's sentence that both are measured on the experimenter changes accordingly.

All the tools for the build are at hand. There is no 3D printer, so every bracket and holder is made of wood, bent aluminium strip or wire.

### Why stepper motors

- **Steps are distance.** A stepper turns by counted steps. With a 10 cm wheel one microstep is 0.1 mm of travel, so the ESP32 can drive to a position exactly. The steps say what the motor was told to do, not what happened; the floor scale measures that.
- **Slow, and it holds.** It creeps at 1 cm/s, stops exactly and stays there. Top speed needs only about 230 turns a minute.
- **Quiet.** With a TMC2209 driver a stepper is nearly silent at low speed. How quiet it is in the sonar's band has to be measured; see below.
- **No transmission.** The wheel sits on the motor shaft.

The brushless aircraft motors are not suitable for the drive. They are made to spin at thousands of turns a minute and cannot run slowly or hold a position, so they would need a large reduction gear and a position sensor. Their controllers also switch the motor current at rates that are typically between 8 and 48 kHz, and the sonar's band lies inside that range. It is agreed that they are left out.

The Raspberry Pi is not needed either. The camera described below is connected to the computer, not to the trolley.

### How the arm follows the travel

![The phone's path: one wave up and down for each step, one wave side to side for each two steps](figures/test-rig-arm-motion.svg)

The ESP32 makes the steps, so it knows the distance travelled at every moment. It sets the two servos from that distance: one wave up and down for each step length, one wave side to side for each two step lengths. The same distance always gives the same arm position, exactly as if the arm were linked to the wheels by rods. Driving backwards runs the waves backwards.

The starting values are a step of 0.65 m, ±2 cm up and down and ±2.5 cm side to side. All three are settings, changed from the computer.

- **Where the numbers come from.** In normal walking the centre of the body moves about 5 cm from lowest to highest and about 5 cm from side to side. In slow walking it moves less up and down and more sideways ([Lin, Gfoehler and Pandy, 2014](https://doi.org/10.1016/j.jbiomech.2014.02.002); Orendurff et al., 2004).
- **The hand is not the body.** The arm adds its own motion and damps some of the body's. The right numbers come from our own measurement: one minute of walking with the phone in the standard posture while the app records the motion sensors. That one recording is made by hand; the rig is then set to match it.
- **The tilt comes for free.** An arm that rocks about a pivot also tilts the phone, by about ±2.5°. A forearm does the same.

### Why servos and not a linkage from the wheels

The first idea was to drive the arm from the wheels through a linkage. The decision is two servos instead, for four reasons:

1. **It is more to build.** A linkage has to carry the motion from the axle to the top of the mast, and the sideways wave needs a 2:1 gear because it runs at half the rate. Two servos and two wires replace all of it.
2. **It cannot be switched off from the computer.** Every comparison of "with hand motion" against "without" would need someone to pull a pin. With servos Claude runs both in one series.
3. **The step is fixed by the wheel.** One wave for each turn of a 10 cm wheel is a step of 31 cm. A real step of 65 cm needs a wheel of 21 cm.
4. **Linkages rattle.** A loose joint clicks, and a click is noise across the sonar's whole band.

A linkage has one advantage: no servo noise. If the servos turn out to be too loud, the first fix is to move them down to the base with longer pushrods, and the second is the linkage.

### How a series runs

Two links, both over Wi-Fi:

- **Computer to rig.** The ESP32 answers simple commands: go home, drive to a distance, run a motion, set the arm, report the state.
- **Computer to phone.** The app is already started and read by script through the USB cable. On the rig the same is done over Android's Wi-Fi debugging, so no cable hangs from the phone. That matters, because the USB socket sits next to the loudspeaker and a microphone. The Wi-Fi link has not been used in this project yet; trying it is the first task of step R1.

The command-line tool gets a `rig` command and reads a series from a file. One run goes like this:

1. The trolley backs against the home stop. As it drives off, the first numbered mark on the floor scale gives its absolute position.
2. For a static run it drives until the scale shows the distance, and waits two seconds for the mast to stop swaying.
3. The phone starts recording. The rig clicks.
4. For a moving run the trolley drives its motion: speed up, steady speed, slow down, stop.
5. The rig clicks again, and the recording ends.
6. The trolley drives home. The step count and the scale are compared over the whole run. Where they differ by more than 2 mm a wheel has slipped, and the run is flagged.
7. The computer pulls the recording, stores the rig's log with it, and analyses it.

A run takes about 20 seconds, so fifty runs take about a quarter of an hour.

Claude writes the ESP32's program. It is loaded once through a USB cable and after that over Wi-Fi.

### Ground truth

The research plan demands that the true distance comes from another instrument than the sonar. On the rig that instrument is a printed scale on the floor. The motor steps are a second, independent measure.

![A piece of the floor scale: a ruler for the eye, a track of fine bars and a track of numbered marks](figures/test-rig-scale.svg)

- **The floor scale.** A paper strip with printed bars is taped to the floor with its zero against the wall, and three infrared sensors under the trolley read it. The trolley is measured against the floor itself, not through a wheel. A slipping wheel, a worn tyre or a wrong wheel size cannot falsify the distance, and no error adds up along the way.
- **It is absolute.** Every 10 cm the strip carries a mark with its own number. After at most 10 cm of travel the trolley knows where it is, whatever happened before.
- **How a mark is built.** A wide bar of 12 mm starts the mark, and its edge nearest the wall lies exactly on the 10 cm point. Seven places follow, 8 mm apart; a narrow bar of 4 mm in a place is a one, an empty place is a zero. Six of them give the number of the mark, which is its distance from the wall in units of 10 cm, lowest bit first. The seventh is a check bit. Nothing else on that track is wider than 4 mm, so the start bar cannot be mistaken. The ESP32 reads the mark track once for each fine bar, so the two tracks stay in step at any speed and in both directions.
- **Width.** Each track is 4 cm wide, so the trolley may wander almost 2 cm to either side before a sensor leaves its track. A third band, 2 cm wide, is a ruler for the eye.
- **How fine it reads.** Counting the edges of the fine bars gives 1 mm. Reading the brightness between two edges should give a few tenths of a millimetre. Both figures have to be confirmed with the sensors that are used. If the contrast on 2 mm bars is too low, a slit of black tape under each sensor narrows its view, or the bars are printed wider.
- **The printer is checked.** A laser printer does not print exactly to scale; the error can reach half a percent and differs between the two directions of the sheet. Each printed piece is measured once against a steel ruler and corrected in software, and the pieces are laid along the tape measure. Two pieces fit side by side on a sheet of A4, so 3 m take about six sheets. Every piece carries absolute marks, so an error on one piece does not travel to the next.
- **One description.** The command-line tool draws the strip for printing, so the printed pattern and the program that reads it come from the same description.
- **The skirting board.** The strip ends at the skirting board, not at the wall itself. That offset is measured once with the tape.
- **Targets stand on marks.** A pole or a box is placed on a printed mark, so its true distance is known when it is put down.
- **The steps.** The step count is compared with the scale all the time. The two are independent, so their agreement is evidence that the distance is right, and their difference shows wheel slip.
- **The feeler.** Touching the wall at the end of a series checks the zero.
- **Indoors only.** The strip needs a floor that takes tape, and the rig is used indoors only. The kind of floor is still to be noted, because joints between tiles disturb both the wheels and the height of the reader.

If the rig is adopted, the research plan's rule on ground truth gets a sentence that allows the floor scale, checked against a ruler and the tape, as the instrument.

For moving runs the time matters as much as the distance: at 1.2 m/s the phone moves 1.2 mm in a millisecond. The scale sensors are read on the ESP32's own clock, and the two clicks tie that clock to the recording. The clicks should give the time to better than a millisecond; that is checked in step R2. The rig's log is stored in the recording's folder: one row every few milliseconds with the time, the distance by the scale, the distance by the steps, the speed and both arm positions.

### The side camera

Nothing on the base can see what the phone itself does a metre above the wheels: the sway of the mast, and the waves that the arm makes. A camera beside the lane can.

- **What it is.** A camera on a stand, connected to the computer and looking at the lane from the side. The research plan already lists such a camera for the walking trials. Nothing is added to the trolley except a printed marker on the phone holder.
- **Two options.** A webcam plugs into the computer with a USB cable and needs nothing else. It gives about 30 frames a second, and its cable has to reach the lane. An old phone has a better sensor and a higher frame rate, and sends its video over Wi-Fi or stores it for copying afterwards; it needs an app and a charger. Either will do, and the choice is made when the camera is set up in step R2.
- **What it measures.** The position of the marker in each frame, along the lane and up and down. Turned to look along the lane, the same camera sees side to side. It shows whether the arm really makes the waves that were set, and how much the mast sways after a stop.
- **How exact it is.** Millimetres, not tenths. With 1920 pixels across a 3 m lane one pixel is about 1.6 mm, and a marker is found to a fraction of a pixel. That is enough to check a wave of ±2 cm. The figure is an expectation until the camera is checked against a ruler.
- **What it is not.** It is not the source of the distance. A webcam blurs a moving trolley, and it delivers its frames late by an unknown few hundredths of a second, which at full speed is centimetres. The floor scale gives the distance. The lamp that flashes with the click places the camera's frames on the rig's clock.
- **It lets Claude see the lane.** A picture before a series shows whether the lane is clear and the target is in place. It does not replace Ziv's word that the lane is clear.

The camera is pointed at the lane only.

### Limits of this simple design

- **Three metres.** The lane is at most 3 m long. At 1.2 m/s the trolley needs 0.7 m to speed up and 0.7 m to stop, which leaves about 1.5 m at a steady speed. The plan's walking approaches (E2.4) start from 5 m; on the rig they start from 3 m at most.
- **It cannot reach the wall at full speed.** Stopping from 1.2 m/s with gentle braking, 1 m/s², takes about 0.7 m. The last part of an approach is always a slowing down, as it is for a person. Targets beside the path can be passed at full speed.
- **The waves are smooth.** A real hand also feels a small jolt at each heel strike. The servos could later replay a motion recorded from a real walk.
- **It goes straight only.** The angle between the phone and the wall is set by hand at the holder.
- **It may drift sideways.** Two wheels never match exactly, so over 3 m the trolley may wander a few centimetres. A second strip under the other side of the trolley would measure the turn: 1 mm of difference between two sides 30 cm apart is 0.2°. The rig starts with one strip. If the drift matters, the second strip measures it and a wooden rod laid on the floor prevents it.
- **Tile joints shake it.** Soft wheels reduce this; how much remains is measured.
- **The cable trails.** The power cable is laid behind the trolley, away from the wall, so that the wheels do not run over it.

## Staying out of the measurement

The rig sits inside the sound field it helps to measure. Each risk gets its own check before any result from the rig is used.

| Risk | Check | If it fails |
| --- | --- | --- |
| Motor or servo noise between 10 and 18 kHz | Record while driving and while standing. The noise level that the app reports must not rise by more than 3 dB | Foam around the motors; lower speed; servos down at the base; as a last resort a motor at the far end of the room that pulls the trolley by a string |
| Echoes from the rig itself. The mast is 0.45 m behind the phone and the base is 1 m below it, both inside the sonar's range | Record in an open room with no target. No echo above the detection limit except the floor. Compare with the same recording hand-held | Turn the mast edge-on to the phone; cover the mast and the base with felt or a blanket |
| Vibration from the wheels and the servos | The phone's own accelerometer while driving with the arm switched off. The shaking must be small against the ±2 cm waves | Softer wheels; lower speed; a strip of board for the wheels to run on |
| The paper strip changes the floor's echo | Record the floor echo with and without the strip | Move the strip farther from the centre line |
| The clamp changes the phone's own echoes | Compare the direct path and the first 0.3 m of the profile with a hand-held recording | A smaller clamp; a holder shaped like a hand |

The mast stands where the user's body stands, and it is far narrower than a body, so its echo should be the smaller of the two. That is an expectation, not a measurement.

## Safety

- **The phone is tied to the arm** with a cord, apart from the clamp.
- **Three limits before the wall:** a position limit in the ESP32, the feeler switch, and a top speed that cannot be raised from the computer.
- **The motors stop** if the ESP32 hears nothing from the computer for one second.
- **A switch on the rig enables the motors.** Claude starts a series only after Ziv has said that the lane is clear.
- **No rig near stairs for now.** The approaches to a drop-off (E3.7) need a tether and a person, and are planned separately.

## Parts

Costs are rough estimates from memory in US dollars, to be checked before buying.

| Part | Number | Status | Approx. cost |
| --- | --- | --- | --- |
| Wooden rods, aluminium strip, wire | | Owned | |
| ESP32 board | 1 | Owned | |
| Stepper motor, NEMA 17, about 40 mm long | 2 | To buy | 10–15 each |
| TMC2209 stepper driver | 2 | To buy | 4–6 each |
| Rubber wheel, about 10 cm, with a hub for a 5 mm shaft | 2 | To buy | 10–20 the pair |
| Free wheel, about 10 cm, fixed | 2 | To buy | 5–10 the pair |
| Hobby servo | 2 | Owned; the type is still to be noted | |
| Mains power supply with a cable | 1 | Owned; 12 V at 3 A is still to be checked | |
| Converter from 12 V to 5 V, 3 A | 1 | To check | 3 |
| Microswitch | 2 | To check | 2 |
| Reflective infrared sensor, line-follower type | 3 | To buy | 1 each |
| Floor scale: paper, a laser printer, tape | | Owned | |
| Piezo buzzer and a small lamp (LED) | 1 | To check | 1 |
| Camera on a stand: a webcam or an old phone | 1 | Either will do; already in the research plan's list | |
| Tripod phone clamp | 1 | Already in the research plan's list | 5–10 |
| Bolts, nuts, washers, wood screws | | To check | 5 |

With the wood, the ESP32, the servos and the power supply at hand, the rest comes to about 60 to 100 dollars.

Photographs of the ESP32 board, the servos, the power supply and any switches settle the entries that are still to be checked.

## Building in two steps

| Step | What is built | Checks | What it gives |
| --- | --- | --- | --- |
| R1 | The Wi-Fi link to the phone. Base, drive, mast, a fixed arm with the phone holder, both switches, the floor scale and its reader, the ESP32 program, the `rig` command | The scale against the tape at five points, within 2 mm. Steps against the scale over twenty runs, which shows how much the wheels slip. The noise and echo checks | Gate G0 on the rig, and every static series against a wall or a target |
| R2 | Pivot, servos, counterweight, click and lamp, the side camera and its marker, the rig's log in the recording | Arm travel against a ruler. The camera against a ruler. The camera and the phone's motion sensors both show the waves that were set. Click timing within 1 ms | Moving approaches with and without hand motion: E2.4, E2.5, and floor tracking on flat ground |

R1 is useful on its own, so the arm can wait until the trolley is proven.

## References

- Lin, Gfoehler and Pandy (2014). Quantitative evaluation of the major determinants of human gait. *Journal of Biomechanics* 47(6):1324–1331. [doi:10.1016/j.jbiomech.2014.02.002](https://doi.org/10.1016/j.jbiomech.2014.02.002)
- Orendurff et al. (2004). The effect of walking speed on center of mass displacement. *Journal of Rehabilitation Research and Development* 41(6):829–834.

Both were found by a web search on 10 December 2026 and read only at the level of the search summary. The figures taken from them are starting values, and the rig is set from our own measurement of a walking hand.
