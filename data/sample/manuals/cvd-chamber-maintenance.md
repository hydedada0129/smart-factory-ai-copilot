# CVD Chamber Maintenance Manual

**Fictional document.** Written for the Smart Factory AI Copilot demo. It describes no real product and must never be
used on real equipment.

Applies to machines CVD-01 to CVD-04. Document number SIM-CVD-100, revision 3.

## 1. Safety before any work

Only technicians with the training certificate "CVD Level 2" may open the chamber. Always work in pairs.

1. Set the machine to MAINTENANCE on the control panel. Never work on a machine that is IDLE or RUNNING.
2. Close the manual gas valves GV-1, GV-2 and GV-3, in this order.
3. Run the nitrogen purge for 20 minutes. The purge lamp must be green for the whole time.
4. Turn the main switch to OFF, attach your personal lock and tag, and keep the key with you.
5. Wait until the chamber wall is below 45 °C before touching it. From normal operation this takes about 90 minutes.

Wear heat-resistant gloves, safety glasses and an antistatic coat. If the gas detector sounds, leave the bay at once and
call the emergency number shown at the exit of Bay C. Do not try to close any valve on the way out.

## 2. Operating limits

| Value | Normal range | Alarm limit |
|---|---|---|
| Chamber temperature | 110 to 130 °C | 140 °C |
| Pump vibration | 1.0 to 2.4 mm/s | 3.5 mm/s |
| Process pressure | 2.0 to 2.6 Torr | below 1.6 Torr |
| Cooling water flow | 12 to 15 litres per minute | below 10 litres per minute |
| Cooling water inlet temperature | 18 to 22 °C | 26 °C |

A value inside the alarm limit but outside its normal range for more than 4 hours should be reported to the shift leader,
even when no alarm has been raised.

## 3. Maintenance schedule

| Interval | Work | Time needed |
|---|---|---|
| Every day | Check cooling water flow and look for leaks | 10 minutes |
| Every week | Clean the loader rails and test the door switch | 30 minutes |
| Every 30 days | Replace the exhaust filter, part EF-220 | 45 minutes |
| Every 90 days | Change the vacuum pump oil | 2 hours |
| Every 180 days | Replace the chamber door seal, part DS-415 | 3 hours |
| Every 12 months | Replace the pump bearings, part PB-073, and calibrate all sensors | 1 day |

Record every job in the maintenance log with the date, the name of the technician and the part's serial number. A job that
is more than 7 days late must be approved by the maintenance manager.

## 4. Alarm TEMP_HIGH: temperature above limit

The chamber is hotter than 140 °C. Critical: stop loading new lots. The lot inside may finish only if the temperature stays
below 150 °C. Above 150 °C the heater is switched off automatically.

Most likely causes, in the order in which to check them:

1. **Cooling water flow too low.** Read flow meter FM-2. If it shows less than 10 litres per minute, clean the strainer in
   the water inlet. A blocked strainer causes about half of all temperature alarms.
2. **Water inlet too warm.** Above 26 °C, call facilities. The machine itself is not at fault.
3. **Thermocouple TC-1 defective.** Compare it with TC-2. If they differ by more than 5 °C, replace TC-1, part TC-K-12.
4. **Heater relay stuck.** If the temperature keeps rising while the heater output shows 0 %, turn the main switch to OFF
   immediately and replace relay HR-9.

After the repair, run the chamber empty at 120 °C for 60 minutes. Release it only if the temperature stays within plus or
minus 2 °C during the last 30 minutes.

## 5. Alarm VIB_HIGH: vibration above limit

The vacuum pump vibrates more than 3.5 mm/s. Critical: strong vibration makes the deposited film uneven and lowers yield.

1. Check that the four pump mounting bolts are tight. The correct torque is 25 Nm. Tighten them crosswise.
2. Check the pump oil level through the sight glass. It must be between the two marks. Dark or milky oil must be changed.
3. Listen to the pump. A grinding noise means worn bearings: replace them with part PB-073 within 24 hours.
4. If the vibration is above 5.0 mm/s, stop the pump at once. Continued operation can destroy the pump shaft.

After a bearing change, let the pump run in for 4 hours without a load. The vibration must then be below 2.0 mm/s.
Inspect every lot that was processed while the alarm was active.

## 6. Alarm PRESSURE_LOW: process pressure low

The process pressure is below 1.6 Torr. Warning: the current lot may finish, but no new lot may start.

1. Check that the gas cylinder still has more than 200 psi. Replace the cylinder if it has less.
2. Check the reading of mass flow controller MFC-1 against its set point. A difference above 3 % means it needs calibration.
3. Do a leak test: close all valves, pump down to 0.01 Torr and wait 10 minutes. If the pressure rises by more than
   0.05 Torr, the chamber leaks. In most cases the door seal DS-415 is worn.

## 7. Alarm LOAD_JAM: loader jam

A wafer carrier is stuck in the loader. Warning: never pull a carrier by hand while the loader has power.

1. Press the loader stop button and wait for the brake to click.
2. Open the service flap and turn the release wheel anticlockwise until the carrier moves back to its start position.
3. Remove the carrier, look for broken wafers and vacuum up all splinters.
4. Clean the rails with isopropyl alcohol, 99 % pure. Do not use oil or grease on the rails.
5. Close the flap and run three empty load cycles before loading a lot.

After three jams within one week, have the loader belt, part LB-310, replaced.

## 8. Alarm DOOR_OPEN and alarm COMM_LOST

**DOOR_OPEN:** the safety door switch reports an open door. Close the door and check that the switch lamp is green. If the
door is closed and the alarm stays, clean the switch contact or replace the switch, part SW-18. Never bypass the switch.

**COMM_LOST:** the machine has not reported for 5 minutes. It keeps working and stores up to 48 hours of events, which it
sends later. Check the network cable at port X4 first, then restart the communication module with the small button beside
the port. Do not restart the machine itself while a lot is inside.

## 9. Changing the vacuum pump oil

Every 90 days, or as soon as the oil is dark or milky. Needs 2.5 litres of oil type SIM-VAC-46 and a new drain plug washer.

1. Do all safety steps in section 1. Let the pump cool down for 60 minutes; warm oil flows better, hot oil burns.
2. Place a container of at least 4 litres under the pump. Open the drain plug and let the oil run out for 15 minutes.
3. Fit the new washer and tighten the drain plug to 18 Nm.
4. Fill in 2.5 litres of new oil. The level must be in the middle between the two marks.
5. Run the pump for 10 minutes, stop it, check the level again and look for leaks.

Bring the old oil to the chemical waste room in Bay A. Never mix it with other waste oil.

## 10. Replacing the chamber door seal

Every 180 days, or after a failed leak test. Needs door seal DS-415 and lint-free cloths.

1. Do all safety steps in section 1. Open the door completely and secure it with the door stay.
2. Pull out the old seal by hand. Never use a metal tool: a scratch in the groove causes a leak that cannot be repaired.
3. Clean the groove with a lint-free cloth and isopropyl alcohol. Let it dry for 5 minutes.
4. Press in the new seal, starting at the four corners. It must not be twisted or stretched. Do not use grease.
5. Close the door and do the leak test from section 6.

Store new seals flat, in the dark and below 25 °C. They may be used for up to 2 years after the date on the bag.

## 11. Return to production

1. Remove your lock and tag. Only the person who attached a lock may remove it.
2. Turn the main switch to ON, open the gas valves in the order GV-3, GV-2, GV-1.
3. Run one test wafer. The film thickness must be 500 nm, plus or minus 10 nm, at all five measuring points.
4. Set the machine to IDLE. The shift leader releases it for production.

## 12. Replacing the exhaust filter

Every 30 days, or when the filter gauge PG-4 shows more than 180 Pa. Needs filter EF-220 and a sealable waste bag.

1. Do steps 1 to 4 of section 1. The exhaust line must be purged, because the used filter contains fine silica dust.
2. Put on a dust mask of class FFP3. Open the two clamps of the filter housing, the lower one first.
3. Slide the used filter straight into the waste bag and close the bag before you move it.
4. Wipe the housing with a damp cloth. Never use compressed air: it spreads the dust through the whole bay.
5. Insert the new filter with the arrow pointing towards the exhaust pipe. Close the upper clamp first, then the lower one.
6. Start the exhaust fan. With a new filter, gauge PG-4 must show between 40 and 70 Pa.

A reading below 40 Pa means that the filter is missing or not seated correctly.

## 13. Changing a gas cylinder

Only two trained people together may change a cylinder. The new cylinder must have stood in Bay C for at least 12 hours, so
that it has the temperature of the room.

1. Close the cylinder valve, then the pressure regulator. Purge the connecting line three times with nitrogen.
2. Loosen the connection slowly with a 27 mm wrench. If you hear gas, tighten it again and call the gas team.
3. Secure the empty cylinder with its cap before you move it. Always use the cylinder trolley, never roll a cylinder.
4. Connect the new cylinder with a new nickel gasket, part NG-06. Gaskets must not be used twice.
5. Open the valve by half a turn and check the connection with the leak detector. The reading must stay below 1 ppm for
   5 minutes.
6. Set the regulator to 30 psi and write the cylinder number into the gas log.

## 14. Calibrating the sensors

Every 12 months, and after a sensor has been replaced. The reference devices are kept in the calibration cabinet in Bay A and
must themselves have a valid certificate.

| Sensor | Reference device | Largest allowed difference |
|---|---|---|
| Thermocouples TC-1 and TC-2 | Reference probe RP-1 at 50, 100 and 130 °C | 1.5 °C |
| Vibration sensor VS-1 | Shaker table ST-2 at 2.0 mm/s | 0.1 mm/s |
| Pressure gauge CM-1 | Reference gauge RG-3 at 1.0 and 2.5 Torr | 0.02 Torr |
| Flow meter FM-2 | Measuring tank, 60 seconds | 0.5 litres per minute |

If a sensor is outside its limit, adjust it on the service page "Sensors" and measure again. Replace a sensor that cannot be
adjusted. Attach the new calibration label, and tell the quality team when the difference was more than twice the limit,
because earlier measurements may have been wrong.

## 15. Film faults and their usual causes

| What you see | Usual cause | What to do |
|---|---|---|
| Film too thick at the edge | Shower head partly blocked | Clean the shower head in the ultrasonic bath for 30 minutes |
| Film uneven in stripes | Pump vibration | See section 5 |
| Small particles on the wafer | Chamber walls need cleaning | Run cleaning recipe CLN-7, which takes 55 minutes |
| Film too thin everywhere | Gas flow too low | See section 6 |
| Film peels off | Wafer was damp or the chamber too cold | Bake the wafers at 110 °C for 20 minutes and check TC-1 |

Run cleaning recipe CLN-7 after every 200 wafers, even when no particles are visible. Afterwards process two dummy wafers
before the first production lot.

## 16. Spare parts kept in Bay A

| Part | Description | Keep in stock |
|---|---|---|
| DS-415 | Chamber door seal | 4 |
| EF-220 | Exhaust filter | 6 |
| PB-073 | Pump bearing set | 2 |
| TC-K-12 | Thermocouple, type K | 5 |
| HR-9 | Heater relay | 2 |
| LB-310 | Loader belt | 1 |
| SW-18 | Door switch | 2 |
| NG-06 | Nickel gasket for gas connections | 20 |

Order a part as soon as fewer than half of the listed number are left. Delivery normally takes 10 working days.
