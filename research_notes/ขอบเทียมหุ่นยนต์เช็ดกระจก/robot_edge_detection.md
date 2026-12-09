# How window-cleaning robots detect glass edges, and what a temporary "virtual frame" must be like for them to see it

Research method note: the fetch tool was blocked for help.ecovacs.com, site-static.ecovacs.com and galaxus.at in this session, so every Ecovacs FAQ and manual figure below comes from search-engine extracts of those pages. I could not open the full documents. Before anyone relies on these numbers for a product decision, re-check them against the original PDF or FAQ. Many of the "review" sites in the results (windowrobotlab, householdrobot, minfutech, autohomebots and similar) look low-authority or auto-generated, and they are flagged where cited.

## Q1. Which models use physical bumpers and which use frameless edge sensors, and where are the sensors?

### Takeaway
Current robots use two systems together. A frame or bumper detection system turns the robot around when it touches a raised edge. A separate system finds frameless edges: optical or laser sensors on the underside or at the corners, or a sensor that notices air leaking out of the suction seal. Ecovacs (W2/W2S/W2 Omni, Mini, 880), Hobot (298, 2S, S7 Pro) and the Mamibot W120-DP claim frameless support. Older or cheaper units such as the Mamibot W120 and W120-T are framed-only. No manufacturer publishes the bumper's height above the glass. Ecovacs only says that on the W2 Omni the "battering ram" sits closer to the glass.

### Cited Findings
- **Ecovacs W2S PRO.** It uses an "optocoupler sensor" that "detects the frame position as it approaches, stopping movement right at the edge". Ecovacs claims a 0.007 s response time. — [Ecovacs W2S PRO](https://www.ecovacs.com/global/winbot-window-cleaning-robot/winbot-w2s-pro)
- **Ecovacs W2S PRO.** Ecovacs markets a "Dual-Axis Edge Detection Architecture with inner–outer dual-axis probing" that adapts to the frame. — [Ecovacs US W2S PRO](https://www.ecovacs.com/us/shop/winbot-window-cleaning-robot/winbot-w2s-pro)
- **W2S Pro Omni.** Ecovacs markets it for "framed windows, frameless glass, shower doors, balcony railings, tiled walls". — [Ecovacs US W2S Pro Omni](https://www.ecovacs.com/us/shop/winbot-window-cleaning-robot/winbot-w2s-pro-omni)
- **W2 Omni.** Ecovacs says the design brings the "battering ram" (bumper) closer to the glass, so the robot can handle "edges and bumps as small as 4mm". This came from a search extract. — [Ecovacs blog](https://www.ecovacs.com/us/blog/how-do-robot-window-cleaners-work)
- **Response-time conflict.** A lab-review site says the W2-series optical sensors react in about 0.2 s, against Ecovacs's 0.007 s claim. The review site is low-authority. — [windowrobotlab](https://windowrobotlab.com/posts/ecovacs-winbot-w2-pro-omni-vs-w2s/)
- **WINBOT 880.** It "automatically knows how to avoid going over any edges" whether the glass is framed or frameless ("Advanced Edge Detection Technology"). The sensors are on the underside, and support says to wipe them with a dry cloth after each cleaning. — [Ecovacs 880](https://ecovacs.com/global/winbot-window-cleaning-robot/winbot-880); [Ecovacs 880 FAQ](https://help.ecovacs.com/us/support/winbot-880/faq-detail?id=15)
- **WINBOT X.** It has "edge detection sensors". If it is placed at the edge of frameless glass, those sensors trigger an alarm. — [Ecovacs FAQ](https://help.ecovacs.com/us/support/faq-detail?id=32)
- **WINBOT Mini.** The spec sheet lists a detectable frame height of 3 mm, a detectable obstacle height of 4 mm, and frame types "with frame and frameless". Ecovacs says its "multiple sensors" handle "low glass edges, frameless glass, or areas where glass panes overlap". — [Ecovacs US Mini](https://www.ecovacs.com/us/shop/winbot-window-cleaning-robot/winbot-mini); [Ecovacs TH Mini](https://www.ecovacs.com/th/winbot-window-cleaning-robot/winbot-mini-grey)
- **Hobot 298.** The manual says "HOBOT has 2-laser sensors for detecting glass edge. These laser sensors cannot be covered by cleaning cloth." The product page says it is "Applicable to frameless windows (Laser sensor detects the edge of the window)". — [Hobot-298 manual](https://autovacbot.com/wp-content/uploads/2019/10/user_manual_hobot_298.pdf); [Hobot 298 page](https://www.hobot.com.tw/hobot-298/)
- **Hobot S7 Pro and 2S.** The ELB sensor reacts to air leaking from the window seal or a frameless edge, so it detects a drop in suction. TechRadar reportedly saw it stop short of a frameless edge on its test glass. — [Hobot S7](https://www.hobot.com.tw/hobot-s7); [TechRadar S7 Pro review](https://www.techradar.com/home/small-appliances/hobot-s7-pro-window-cleaning-robot-review); [minfutech (secondary)](https://minfutech.com/window-cleaning-robot-safety/)
- **Hobot 2S.** Retail listings say its "edge-leakage sensors detect slight lifts around seals or frameless edges". One low-authority site describes its edge sensing as "ultrasonic", which I could not verify. — [Newegg Hobot-2S](https://www.newegg.com/p/0UH-00DY-00004); [householdrobot (low authority)](https://householdrobot-net.pages.dev/best/window-cleaner-frameless)
- **Mamibot W120 and W120-T.** The manual says "Do not use it on frameless glass", and another says "frameless glass / windows cleaning is not applicable". The edge detection sensor is on the bottom of the unit. — [Mamibot W120 manual](https://manuals.plus/mamibot/w120-iglassbot-robot-window-cleaner-manual); [W120-T manual](https://manuals.online/mamibot/vacuum-cleaner/iglassbot-w120-t/user-manual/126r3)
- **Mamibot W120-DP.** Its listing claims cleaning "even on frameless glass, by detecting edges and obstacles". — [manuals.plus W120-DP](https://manuals.plus/asin/B0DC67MQ46)
- **Mister Robot Air Walker (Thai market).** A Thai review says it has sensors at the four corners to stop it running off frameless glass, walls or panels. — [thanop.com review](https://www.thanop.com/mister-robot-air-walker-review/)
- **AlfaBot GLS480.** A review reports that it uses "coupler sensors rather than laser detection" for edges. — [windowrobotlab (low authority)](https://windowrobotlab.com/posts/alfabot-gls480-window-cleaning-robot-review/)
- **Patent evidence on mechanism.** An Ecovacs-family patent describes a window-wiping robot that uses its suction cup to detect frameless edges and bump-like obstacles, and notes that a collision plate around the robot's edge could do the same detection. — [US patent 10423160](https://image-ppubs.uspto.gov/dirsearch-public/print/downloadPdf/10423160)
- **Bumper-only robots.** A buyer guide says basic models with only bumper sensors "will fail and likely fall" on truly frameless glass. This is a secondary source. — [minfutech frameless guide](https://minfutech.com/window-cleaning-robots-for-frameless-glass/)

### Inferences
- These robots appear to have two independent detection paths. A raised frame trips the bumper or frame sensor, and a missing glass surface (optical) or a loss of seal (air pressure) trips the frameless path. A virtual frame could aim at either path. A raised strip of roughly 5 mm or more targets the bumper path. A strip that makes the optical sensor "see" no glass, such as a dark or matte, non-reflective band, would target the optical path, but no source confirms that this works.
- Hobot's ELB, or leak-based, detection would only react to a virtual frame that physically breaks the seal. A thin tape would not do that, so on Hobot a raised rail is the relevant approach.

### Gaps
- No manufacturer publishes the bumper's height above the glass, or where the optical edge sensors sit in mm. I found no reliable source for a "4 corner sensors" layout on the Winbot 880.
- I found no official sources for Xiaomi, Dreame, Cecotec or Alfawise window robots. The Hobot LEGEE 7 manual excerpt had no sensor or size data. I found nothing on the Mamibot W200.
- No source says what an optical edge sensor reads from tinted, mirrored or tape-covered glass.

## Q2. What do manufacturers say about frameless glass, railings, gaps, seams, cracks and minimum frame height?

### Takeaway
The figure that recurs most is a **frame at least 5 mm thick or high**. Ecovacs WINBOT X, W1 Pro and W2 Omni say do not use the robot on frames under 5 mm, and Hobot says the sash must be at least 5 mm with sealant at more than 30°. Newer Ecovacs specs claim detection down to a 3 mm frame and a 4 mm obstacle. Every brand says to start at least 8–10 cm from any edge. Ecovacs warns against frameless panels with gaps between them.

### Cited Findings
- **WINBOT X.** "WINBOT X can identify frames that are at least 5mm (0.2'') thick. WINBOT X should NOT be used on framed windows with frames smaller than 5mm (0.2'') thick." — [Ecovacs FAQ id=102](https://help.ecovacs.com/global/support/faq-detail?id=102)
- **WINBOT X.** It can "move across a window frame smaller than 5mm" thick and trigger an alarm. — [Ecovacs FAQ](https://help.ecovacs.com/us/support/faq-detail?id=26)
- **W1 Pro manuals.** "Do not use WINBOT on a framed window with a frame narrower than 5 mm (0.2 in)". The minimum glass thickness is 3 mm and mirrors must be at least 4 mm. On frameless glass, keep the robot more than 10 cm from the edge. — [W1 Pro manual (THD)](https://images.thdstatic.com/catalog/pdfImages/52/52d6f545-a943-4db3-975e-48036c171d00.pdf); [W1 Pro AU manual 2026](https://site-static.ecovacs.com/upload/file/support/2026/07/22/062148_6741$WINBOTW1PROInstructionManual-AU.pdf)
- **CHOICE (Australia) on the W1 Pro.** The manual never explicitly endorses frameless glass, but Ecovacs told CHOICE that the robot has edge detection and can be used on frameless glass. CHOICE paraphrases the 5 mm rule as an edge that must be "at least 5 mm high". — [CHOICE W1 Pro review](https://www.choice.com.au/home-and-living/laundry-and-cleaning/vacuum-cleaners/articles/ecovacs-winbot-w1-pro-review)
- **W2 Omni manual.** "Do not use the Appliance on a framed glass with a frame smaller than 5 mm (0.2 in)." The manual also advises against use near narrow gaps close to the robot's height, and suggests placing the robot in the gap first to confirm it can pass. — [W2 Omni manual (manuals.plus)](https://manuals.plus/ecovacs/w2omni-robotic-window-cleaner-manual); [W2 Omni PDF](https://cdn.shopify.com/s/files/1/0603/4509/0299/files/W2_OMNI_instruction.pdf)
- **W2 FAQ, "What kinds of glass surfaces cannot be used".** This is from a search extract. The FAQ lists as unsuitable "obstacles less than 4mm in height or borders less than 3mm in height", and warns that rails under 78 mm high nearby may cause the robot to become stuck. — [Ecovacs FAQ id=1613](https://help.ecovacs.com/us/support/faq-detail?id=1613)
- **Unnamed model, spec vs. safety rule.** A review notes that one model's spec table gives a 3 mm minimum detectable frame, while its safety section says not to use it on frames under 5 mm (manual p.2). On frameless glass the manual says to start more than 10 cm from the edge (p.14). — [The Home Picker](https://thehomepicker.com/window-cleaning-robot-worth-it/)
- **WINBOT X placement.** Place it "at least 10cm (4") away from edges, window corners, window frames or other obstacles so its sensors can function properly". — [Ecovacs FAQ](https://help.ecovacs.com/ca/support/faq-detail?id=383)
- **Corner alert.** If the robot is attached too close to the frame, it alarms because it "cannot detect the frame properly". — [Ecovacs FAQ id=2493](https://help.ecovacs.com/uk/support/faq-detail?id=2493)
- **Hobot manual.** It advises against windows with flat sashes or thin sealant. The sash should be at least 5 mm thick, with the sealant angled more than 30° to the glass. In auto mode, keep the robot at least 10 cm from the frame. — [Hobot manual PDF (HU distributor)](https://www.hobothungary.hu/shop_ordered/47875/pic/HBS7P-manual-EN-V2-20250214.pdf); [Hobot 2S manual (manua.ls)](https://www.manua.ls/hobot/2s/manual)
- **Hobot 2S listings.** Not for frames with non-rectangular (rounded) edges. — [Amazon.sg Hobot-2S](https://www.amazon.sg/HOBOT-2S-Cleaning-Automatic-Ultrasonic-Smartphone/dp/B097CM7P9L)
- **Mamibot W120-T and W120-DP.** "Ensure the edge … is 8cm or more away from window frames or corners before cleaning." — [W120-T manual](https://manuals.online/mamibot/vacuum-cleaner/iglassbot-w120-t/user-manual/126r3); [W120-DP](https://manuals.plus/asin/B0DC67MQ46)
- **Railings and balconies (Galaxus Q&A, W1 Pro).** Users and answers say a fall cannot be completely ruled out: always attach the safety rope to a stable anchor and clean glass panes with gaps between them individually. — [Galaxus W1 Pro Q&A](https://www.galaxus.at/en/s2/product/questions/ecovacs-winbot-w1-pro-fensterputzroboter-20373264)
- **Lifted edges.** A lifted window-film edge will lift the suction seal as the unit crosses it. — [stonebotclean (low authority)](https://stonebotclean.com/window-cleaning-robot-frameless-tinted-glass/)

### Inferences
- To be recognised as a frame, a virtual frame should be **at least 5 mm high (thick), preferably 6–10 mm**. It should have a square, not rounded, vertical face toward the robot, so it is caught by the bumper rather than ridden over. It must be stiff enough not to compress or flex under bumper contact. Hobot's rule of a sealant angle over 30° suggests that a sloped or chamfered strip can be climbed or missed. A rigid square-section rail, such as an aluminium or PVC angle or square bar, fits all the stated rules better than foam tape.
- The strip must also sit below about 78 mm. Ecovacs warns that rails under 78 mm high next to the robot can trap it. This matters for the W2 family's tether, base station and body clearance, but this inference is weak because the figure came from a search extract.
- Note the conflict: newer Ecovacs specs claim 3 mm frame and 4 mm obstacle detection, but safety texts still say 5 mm. Design to 5 mm or more.

### Gaps
- No manufacturer statement on cracks, apart from general warnings about damaged glass. No source gives a stiffness or force spec for a "frame".
- No official Ecovacs or Hobot statement specifically on frameless glass balustrades, apart from the W2S Pro Omni marketing claim that it handles "balcony railings".

## Q3. How does a robot behave when it crosses a gap between two panels?

### Takeaway
Small gaps under about 3 mm are reportedly passable on Ecovacs units. Larger gaps either trigger edge detection, so the robot treats the gap as the end of the glass and turns around (user report, about 5 mm gap on a W2 Omni), or leak air, which breaks suction and risks a fall. Every source recommends cleaning each panel separately.

### Cited Findings
- **Ecovacs via CHOICE.** The robot "should be able to travel across gaps less than 3mm without issue". The manuals warn against frameless glass pieces with a gap between them because of poor attachment. — [CHOICE](https://www.choice.com.au/home-and-living/laundry-and-cleaning/vacuum-cleaners/articles/ecovacs-winbot-w1-pro-review)
- **Galaxus user, W2 Omni, balcony glazing with about a 5 mm gap.** The robot "considers the gap to be the end of the disc and turns around". Another user reported slipping at a small staircase gap. Both are anecdotal and come from a search extract. — [Galaxus W2 Omni Q&A](https://galaxus.at/en/s2/questionandanswer/does-anyone-have-experience-of-using-balcony-glazing-with-a-gap-approx-5mm-from-glass-to-glass-we-wa-691904)
- **Retail guide.** If the robot tries to cross the gap between two panels, "air will leak through the gap, the suction will fail, and the robot will fall. You must clean each panel as an independent session." This is a secondary source. — [cleverobot safety guide](https://www.cleverobot.com/window-cleaning-robot-safety-guide.html)
- **OVOX R8 manual.** "Do not use the robot if the gap between glass panels is less than 2 cm, as it may not detect the gap and could lose suction and fall." — [OVOX R8 manual](https://manuals.plus/ovox/r8-window-cleaning-robot-manual)
- **Hobot ELB.** Leak sensors detect the suction drop at a gap and reverse the robot. — [minfutech (secondary)](https://minfutech.com/window-cleaning-robot-safety/); [Hobot S7](https://www.hobot.com.tw/hobot-s7)
- **WINBOT Mini.** Ecovacs claims it handles "areas where glass panes overlap". — [Ecovacs TH Mini](https://www.ecovacs.com/th/winbot-window-cleaning-robot/winbot-mini-grey)

### Inferences
- Gaps of roughly 3–20 mm are the dangerous zone. They may be too small to be read reliably as an edge (OVOX says gaps under 2 cm may go undetected), but big enough to leak suction. Bridging such a gap with a raised rail of 5 mm or more along the joint, so the robot treats each panel as framed, matches the manufacturers' "clean each panel separately" advice. Covering the gap flush with tape is the opposite approach. It aims to keep suction, but it leaves a soft step and could lift the seal (see the lifted-film warning above).

### Gaps
- No manufacturer gives an exact maximum crossable gap beyond the "<3 mm" Ecovacs statement relayed by CHOICE.

## Q4. Do users add tape, strips or rails to create a virtual edge, and does it work?

### Takeaway
I found **no** forum post, Reddit thread, Amazon Q&A or Pantip thread documenting a tape, strip or rail used as a virtual frame. Several searches in English and Thai returned only buyer guides. This is a real evidence gap.

### Cited Findings
- Searches for tape, masking tape or strip workarounds on frameless glass returned only buyer guides. The closest related advice is a placement rule: start more than 10 cm from the edge. — [The Home Picker](https://thehomepicker.com/window-cleaning-robot-worth-it/); [autohomebots](https://autohomebots.com/vetted/best-window-cleaning-robot-for-frameless-glass/)
- The recommended mitigation is a tether to a stable anchor, not a DIY edge. — [homeownershub](https://www.homeownershub.com/cleaning/cleaning-large-exterior-low-e-windows-frameless-glass-rail-3529515-.htm); [Galaxus](https://www.galaxus.at/en/s2/product/questions/ecovacs-winbot-w1-pro-fensterputzroboter-20373264)
- A lifted film edge lifts the seal, so a thin tape edge could cause seal loss rather than be detected as a frame. — [stonebotclean (low authority)](https://stonebotclean.com/window-cleaning-robot-frameless-tinted-glass/)
- Thai search results (Pantip query) returned product and review pages, not user threads. — [lnkreview](https://www.lnkreview.com/robotic-window-cleaner-bestbuy.html); [winniegadget Hobot S6 Pro](https://www.winniegadget.com/content/34287/)

### Inferences
- Thin tape (0.1–1 mm) is far below every stated detectable frame height of 3–5 mm. It is unlikely to trigger the bumper path and may only cause a small seal leak. Whether a dark or matte tape could trigger the optical edge sensors is untested.

### Gaps
- No empirical user reports exist in the sources I reached. Reddit, Amazon Q&A and Pantip were not reachable through search results, and fetching was blocked.

## Q5. Minimum glass panel size

### Takeaway
Original WINBOT: 30 × 40 cm. WINBOT Mini and Neo Mini: 22 × 25 cm. Hobot 2S: 40 × 40 cm, though listings say 15 × 15 in (about 38 cm). Hobot 388: under 13 × 13 in, use manual or app control. Narrow tall panes must be cleaned with the robot aligned to the long side.

### Cited Findings
- Ecovacs FAQ: "WINBOT supports a minimum window size of 30 × 40 cm". On narrow tall glass, align the robot with the long side or it may get stuck and alarm. The fix is to rotate it 90°. — [Ecovacs FAQ](https://help.ecovacs.com/se/support/faq-detail?id=1311)
- WINBOT Mini and Neo Mini: minimum window 22 × 25 cm. The Mini can clean small windows with one side under 30 cm, and windows with guardrails or security bars. — [Ecovacs Mini](https://www.ecovacs.com/th-en/winbot-window-cleaning-robot/winbot-mini-grey); [Ecovacs Neo Mini](https://www.ecovacs.com/au/winbot-window-cleaning-robot/winbot-neo-mini)
- Hobot 2S: minimum window 40 × 40 cm, against retailer listings of 15 × 15 in. — [Newegg](https://www.newegg.com/p/0UH-00DY-00004); [manualslib Hobot 2S](https://www.manualslib.com/manual/2776598/Hobot-Hobot-2s.html)
- Hobot 388: for windows under 13 × 13 in, use the remote or app for manual navigation. — [manuals.plus Hobot-388](https://manuals.plus/asin/B083TGJ2YY)

### Inferences
- A virtual frame shrinks the usable panel by the strip width plus the 8–10 cm start clearance, so on small panes the enclosed area must still exceed about 30 × 40 cm for full-size Winbots and about 40 × 40 cm for the Hobot 2S.

### Gaps
- I did not find minimum sizes for the W2, W2S, W2 Omni or Hobot LEGEE in accessible sources.
