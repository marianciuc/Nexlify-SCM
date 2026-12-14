# Figma inventory — file zQOUNHgUz6C9AAqx8m8P4q

Read-only recon via official Figma MCP (get_metadata / get_variable_defs). Generated 2026-11-24.
Pages: 1:2 Foundations, 1:3 Components, 1:4 Patterns, 1:5–1:13 screens, 1:14 Flows, 1:15 Prototype.

Legend for screen variants: base = default light desktop; dark = '· Dark' copy; tablet = '· Tablet' 1024-wide copy; state codes from '· Stan XX' (inferred: L=loading, E=empty, S=alternate/success/special state, X=error/exception; numbered 1..n). 'OVERLAY CLONE' = DLG/DRW frame that duplicates base screen + Scrim + Dialog/Sheet/Drawer.

## Page 1:2 Foundations (frames)
- 23:99 Foundations / Brand (1440x1534): header, hero, Warianty znaku, Pole ochronne i minimalny rozmiar, Typografia marki, Paleta marki
- 23:262 Foundations / Color — Light (1440x1710): Powierzchnie, Akcje, Stany i obramowania, Sidebar, Wykresy i nakładka, Statusy, Trasy i przestrzenie
- 23:575 Foundations / Color — Dark (same structure)
- 24:53 Foundations / Typography
- 24:123 Foundations / Spacing, Radius, Elevation (Spacing 24:127, Radius 24:186, Elevation 24:204)
- 24:222 Foundations / Layout & Grid (incl. "Breakpointy (Tailwind)" 24:269)
- 24:272 Foundations / Contrast (WCAG 2.2 AA)

## Tokens (from get_variable_defs on 23:262, 23:575, 24:53, 24:123, 23:99, 24:222, 7:279, 36:3915, 124:125)
Naming is shadcn/Tailwind v4 CSS-variable style (`var(--x)`, `calc(var(--spacing) * n)`), two modes Light / Dark.

### Semantic colors (Light → Dark)
| token | light | dark |
|---|---|---|
| --background | #ffffff | #0a0f12 |
| --foreground | #0a0f12 | #f7f9fb |
| --card / --popover | #ffffff | #151a1e |
| --card-foreground / --popover-foreground | #0a0f12 | #f7f9fb |
| --muted | #f0f3f5 | #232a2f |
| --muted-foreground | #4e5860 | #9aa5ac |
| --primary | #01606e | #80ccdb |
| --primary-foreground | #ffffff | #0a0f12 |
| --secondary | #f0f3f5 | #232a2f |
| --secondary-foreground | #151a1e | #f7f9fb |
| --accent | #edfafc | #053b44 |
| --accent-foreground | #053b44 | #d6f2f8 |
| --destructive | #dc2626 | #f87171 |
| --destructive-foreground | #ffffff | #450a0a |
| --success / -foreground | #047857 / #ffffff | #34d399 / #022c22 |
| --warning / -foreground | #f59e0b / #451a03 | #fbbf24 / #451a03 |
| --info / -foreground | #2563eb / #ffffff | #60a5fa / #172554 |
| --border | #e1e6ea | #394249 |
| --input | #6b767e | #6b767e |
| --ring | #137686 | #4faec0 |
| --overlay | #0a0f127a | #000000a8 |
| --sidebar | #f7f9fb | #151a1e |
| --sidebar-foreground | #151a1e | #e1e6ea |
| --sidebar-primary / -foreground | #01606e / #ffffff | #80ccdb / #0a0f12 |
| --sidebar-accent / -foreground | #f0f3f5 / #151a1e | #232a2f / #f7f9fb |
| --sidebar-border | #e1e6ea | #232a2f |
| --sidebar-ring | #137686 | #4faec0 |
| --chart-1..5 | #137686 #d97706 #7c3aed #059669 #e11d48 | #80ccdb #fbbf24 #a78bfa #34d399 #fb7185 |
| --route-1..8 | #137686 #d97706 #7c3aed #059669 #e11d48 #2563eb #a16207 #c026d3 | #80ccdb #fbbf24 #a78bfa #34d399 #fb7185 #60a5fa #facc15 #e879f9 |
| --ws-buyer/seller/warehouse/logistics/driver/platform/company | #059669 #d97706 #ea580c #0284c7 #0284c7 #e11d48 #4e5860 | same in dark |

### Status triplets (fg / bg / border)
| tone | light | dark |
|---|---|---|
| neutral | #394249 / #f0f3f5 / #e1e6ea | #e1e6ea / #232a2f / #394249 |
| info | #1d4ed8 / #eff6ff / #bfdbfe | #93c5fd / #172554 / #1e40af |
| progress | #6d28d9 / #f5f3ff / #ddd6fe | #c4b5fd / #2e1065 / #5b21b6 |
| warning | #92400e / #fffbeb / #fde68a | #fcd34d / #451a03 / #92400e |
| success | #047857 / #ecfdf5 / #a7f3d0 | #6ee7b7 / #022c22 / #065f46 |
| danger | #b91c1c / #fef2f2 / #fecaca | #fca5a5 / #450a0a / #991b1b |
| muted | #4e5860 / #f7f9fb / #e1e6ea | #9aa5ac / #151a1e / #232a2f |

### Primitive palettes (Brand page)
- petrol/50..950: #edfafc #d6f2f8 #b2e3ed #80ccdb #4faec0 #2d90a2 #137686 #01606e #034d58 #053b44 #03252b
- steel/50..950: #f7f9fb #f0f3f5 #e1e6ea #cbd3d8 #9aa5ac #6b767e #4e5860 #394249 #232a2f #151a1e #0a0f12
- Mapping: primary = petrol/700 (light) / petrol/300 (dark); ring = petrol/600 / petrol/400; neutrals = steel.

### Typography (font-sans = IBM Plex Sans, font-mono = IBM Plex Mono)
| style | weight | size/line-height | letter-spacing |
|---|---|---|---|
| display | SemiBold 600 | 30/36 | -2 |
| kpi | SemiBold 600 | 28/32 | -1 |
| heading/1 | SemiBold 600 | 24/32 | -1 |
| heading/2 | SemiBold 600 | 20/28 | -0.5 |
| heading/3 | SemiBold 600 | 16/24 | 0 |
| body/lg | Regular 400 | 16/24 | 0 |
| body/lg-strong | Medium 500 | 16/24 | 0 |
| body | Regular 400 | 14/20 | 0 |
| body/strong | Medium 500 | 14/20 | 0 |
| caption | Regular 400 | 12/16 | 0 |
| caption/strong | Medium 500 | 12/16 | 0 |
| mono | Plex Mono Regular 400 | 13/20 | 0 |
| mono/strong | Plex Mono Medium 500 | 13/20 | 0 |
(letter-spacing values as reported by Figma; likely percent → e.g. -2% ≈ tracking-tight)

### Spacing (Tailwind base --spacing = 4px)
0.5=2, 1=4, 1.5=6, 2=8, 3=12, 4=16, 5=20, 6=24, 8=32, 10=40, 12=48, 16=64, 20=80, 24=96

### Radius
--radius-sm 6, --radius-md 8, --radius-lg 10, --radius-xl 14, full = calc(infinity*1px) = 9999

### Elevation (effect styles)
- shadow/xs: 0 1 2 0 #0A0F120D
- shadow/sm: 0 1 3 0 #0A0F121A, 0 1 2 -1 #0A0F121A
- shadow/md: 0 4 6 -1 #0A0F121A, 0 2 4 -2 #0A0F121A
- shadow/lg: 0 10 15 -3 #0A0F121A, 0 4 6 -4 #0A0F121A
- shadow/xl: 0 20 25 -5 #0A0F121A, 0 8 10 -6 #0A0F121A
(= Tailwind default shadow scale tinted with steel/950)

### Layout
- Desktop frames 1440 wide (sidebar 256 expanded, main 1184, Topbar 56h, content padding 32, content width 1120, 2-col detail = 736 + 24 gap + 360).
- Tablet copies 1024 wide; mobile (driver) 390x844 with 44 status bar, MobileHeader 56, MobileBottomBar 72.

## Page 1:3 Components — component sets
Component sets sit in sections; each set is preceded by a 'doc · <Name>' description frame (skipped). Props parsed from variant names. 'variant ids' lists every variant node id.

### Section: Icons (6:2, 1640x1406)
- **Icon** grid 6:6: 124 icon components `Icon/<name>` (24x24): file-pen, send, package-check, clock, credit-card, badge-check, package-open, truck, circle-check, message-square-warning, circle-x, package-x, shield-alert, hourglass, calendar-check, triangle-alert, file-text, circle-dashed, alarm-clock, file-diff, list-ordered, grid-3x3, loader, route, forklift, megaphone, lock, messages-square, award, star, timer-off, shield-question, merge, pause, shield-check, ban, chevron-down, chevron-right, chevron-left, chevron-up, chevrons-up-down, check, x, plus, minus, search, funnel, ellipsis, ellipsis-vertical, download, upload, calendar, bell, settings, user, log-out, menu, arrow-up, arrow-down, arrow-up-down, arrow-left, arrow-right, info, circle-alert, eye, eye-off, copy, trash-2, pencil, external-link, refresh-cw, map-pin, package, warehouse, shopping-cart, store, building-2, map, camera, scan-barcode, wifi-off, inbox, file-spreadsheet, layers, boxes, scale, banknote, trending-up, trending-down, sun, moon, languages, circle-help, panel-left, house, layout-dashboard, clipboard-list, receipt, users, key-round, webhook, pen-line, image, phone, navigation, grip-vertical, sliders-horizontal, columns-3, gavel, file-up, history, circle-dot, list-filter, tag, percent, container, ship, qr-code, printer, save, rotate-ccw, undo-2, mail, zap
  - ids: Icon/file-pen=6:11, Icon/send=6:17, Icon/package-check=6:26, Icon/clock=6:32, Icon/credit-card=6:39, Icon/badge-check=6:45, Icon/package-open=6:53, Icon/truck=6:62, Icon/circle-check=6:68, Icon/message-square-warning=6:75, Icon/circle-x=6:82, Icon/package-x=6:92, Icon/shield-alert=6:99, Icon/hourglass=6:107, Icon/calendar-check=6:116, Icon/triangle-alert=6:123, Icon/file-text=6:132, Icon/circle-dashed=6:144, Icon/alarm-clock=6:154, Icon/file-diff=6:162, Icon/list-ordered=6:172, Icon/grid-3x3=6:181, Icon/loader=6:193, Icon/route=6:200, Icon/forklift=6:211, Icon/megaphone=6:218, Icon/lock=6:224, Icon/messages-square=6:230, Icon/award=6:236, Icon/star=6:241, Icon/timer-off=6:250, Icon/shield-question=6:257, Icon/merge=6:264, Icon/pause=6:270, Icon/shield-check=6:276, Icon/ban=6:282, Icon/chevron-down=6:287, Icon/chevron-right=6:292, Icon/chevron-left=6:297, Icon/chevron-up=6:302, Icon/chevrons-up-down=6:308, Icon/check=6:313, Icon/x=6:319, Icon/plus=6:325, Icon/minus=6:330, Icon/search=6:336, Icon/funnel=6:341, Icon/ellipsis=6:348, Icon/ellipsis-vertical=6:355, Icon/download=6:362, Icon/upload=6:369, Icon/calendar=6:377, Icon/bell=6:383, Icon/settings=6:389, Icon/user=6:395, Icon/log-out=6:402, Icon/menu=6:409, Icon/arrow-up=6:415, Icon/arrow-down=6:421, Icon/arrow-up-down=6:429, Icon/arrow-left=6:435, Icon/arrow-right=6:441, Icon/info=6:448, Icon/circle-alert=6:455, Icon/eye=6:461, Icon/eye-off=6:469, Icon/copy=6:475, Icon/trash-2=6:484, Icon/pencil=6:490, Icon/external-link=6:497, Icon/refresh-cw=6:505, Icon/map-pin=6:511, Icon/package=6:519, Icon/warehouse=6:527, Icon/shopping-cart=6:535, Icon/store=6:542, Icon/building-2=6:551, Icon/map=6:558, Icon/camera=6:564, Icon/scan-barcode=6:575, Icon/wifi-off=6:586, Icon/inbox=6:592, Icon/file-spreadsheet=6:602, Icon/layers=6:609, Icon/boxes=6:625, Icon/scale=6:634, Icon/banknote=6:641, Icon/trending-up=6:647, Icon/trending-down=6:653, Icon/sun=6:666, Icon/moon=6:671, Icon/languages=6:681, Icon/circle-help=6:688, Icon/panel-left=6:694, Icon/house=6:700, Icon/layout-dashboard=6:708, Icon/clipboard-list=6:718, Icon/receipt=6:725, Icon/users=6:733, Icon/key-round=6:739, Icon/webhook=6:746, Icon/pen-line=6:752, Icon/image=6:759, Icon/phone=6:764, Icon/navigation=6:769, Icon/grip-vertical=6:779, Icon/sliders-horizontal=6:792, Icon/columns-3=6:799, Icon/gavel=6:808, Icon/file-up=6:816, Icon/history=6:823, Icon/circle-dot=6:829, Icon/list-filter=6:836, Icon/tag=6:842, Icon/percent=6:849, Icon/container=6:858, Icon/ship=6:867, Icon/qr-code=6:883, Icon/printer=6:890, Icon/save=6:897, Icon/rotate-ccw=6:903, Icon/undo-2=6:909, Icon/mail=6:915, Icon/zap=6:920

### Section: Brand (7:2, 880x510)
- **Brand/Logo** set=7:28 variants=3 (first variant 32x32); props: Type=[Mark, Lockup, Lockup SCM]
  - variant ids: Type=Mark=7:3; Type=Lockup=7:10; Type=Lockup SCM=7:18

### Section: Buttons (7:32, 1260x2300)
- **Button/Default** set=7:279 variants=30 (first variant 86x36); props: Variant=[default, secondary, outline, ghost, destructive, link]; State=[Default, Hover, Focus, Disabled, Loading]
  - variant ids: Variant=default, State=Default=7:33; Variant=default, State=Hover=7:40; Variant=default, State=Focus=7:47; Variant=default, State=Disabled=7:54; Variant=default, State=Loading=7:61; Variant=secondary, State=Default=7:74; Variant=secondary, State=Hover=7:81; Variant=secondary, State=Focus=7:88; Variant=secondary, State=Disabled=7:95; Variant=secondary, State=Loading=7:102; Variant=outline, State=Default=7:115; Variant=outline, State=Hover=7:122; Variant=outline, State=Focus=7:129; Variant=outline, State=Disabled=7:136; Variant=outline, State=Loading=7:143; Variant=ghost, State=Default=7:156; Variant=ghost, State=Hover=7:163; Variant=ghost, State=Focus=7:170; Variant=ghost, State=Disabled=7:177; Variant=ghost, State=Loading=7:184; Variant=destructive, State=Default=7:197; Variant=destructive, State=Hover=7:204; Variant=destructive, State=Focus=7:211; Variant=destructive, State=Disabled=7:218; Variant=destructive, State=Loading=7:225; Variant=link, State=Default=7:238; Variant=link, State=Hover=7:245; Variant=link, State=Focus=7:252; Variant=link, State=Disabled=7:259; Variant=link, State=Loading=7:266
- **Button/Small** set=7:529 variants=30 (first variant 78x32); props: Variant=[default, secondary, outline, ghost, destructive, link]; State=[Default, Hover, Focus, Disabled, Loading]
  - variant ids: Variant=default, State=Default=7:283; Variant=default, State=Hover=7:290; Variant=default, State=Focus=7:297; Variant=default, State=Disabled=7:304; Variant=default, State=Loading=7:311; Variant=secondary, State=Default=7:324; Variant=secondary, State=Hover=7:331; Variant=secondary, State=Focus=7:338; Variant=secondary, State=Disabled=7:345; Variant=secondary, State=Loading=7:352; Variant=outline, State=Default=7:365; Variant=outline, State=Hover=7:372; Variant=outline, State=Focus=7:379; Variant=outline, State=Disabled=7:386; Variant=outline, State=Loading=7:393; Variant=ghost, State=Default=7:406; Variant=ghost, State=Hover=7:413; Variant=ghost, State=Focus=7:420; Variant=ghost, State=Disabled=7:427; Variant=ghost, State=Loading=7:434; Variant=destructive, State=Default=7:447; Variant=destructive, State=Hover=7:454; Variant=destructive, State=Focus=7:461; Variant=destructive, State=Disabled=7:468; Variant=destructive, State=Loading=7:475; Variant=link, State=Default=7:488; Variant=link, State=Hover=7:495; Variant=link, State=Focus=7:502; Variant=link, State=Disabled=7:509; Variant=link, State=Loading=7:516
- **Button/Large** set=7:779 variants=30 (first variant 102x40); props: Variant=[default, secondary, outline, ghost, destructive, link]; State=[Default, Hover, Focus, Disabled, Loading]
  - variant ids: Variant=default, State=Default=7:533; Variant=default, State=Hover=7:540; Variant=default, State=Focus=7:547; Variant=default, State=Disabled=7:554; Variant=default, State=Loading=7:561; Variant=secondary, State=Default=7:574; Variant=secondary, State=Hover=7:581; Variant=secondary, State=Focus=7:588; Variant=secondary, State=Disabled=7:595; Variant=secondary, State=Loading=7:602; Variant=outline, State=Default=7:615; Variant=outline, State=Hover=7:622; Variant=outline, State=Focus=7:629; Variant=outline, State=Disabled=7:636; Variant=outline, State=Loading=7:643; Variant=ghost, State=Default=7:656; Variant=ghost, State=Hover=7:663; Variant=ghost, State=Focus=7:670; Variant=ghost, State=Disabled=7:677; Variant=ghost, State=Loading=7:684; Variant=destructive, State=Default=7:697; Variant=destructive, State=Hover=7:704; Variant=destructive, State=Focus=7:711; Variant=destructive, State=Disabled=7:718; Variant=destructive, State=Loading=7:725; Variant=link, State=Default=7:738; Variant=link, State=Hover=7:745; Variant=link, State=Focus=7:752; Variant=link, State=Disabled=7:759; Variant=link, State=Loading=7:766
- **IconButton** set=7:933 variants=30 (first variant 32x32); props: Size=[Small, Default, Driver]; Variant=[default, secondary, outline, ghost, destructive]; State=[Default, Disabled]
  - variant ids: Size=Small, Variant=default, State=Default=7:783; Size=Small, Variant=default, State=Disabled=7:788; Size=Small, Variant=secondary, State=Default=7:793; Size=Small, Variant=secondary, State=Disabled=7:798; Size=Small, Variant=outline, State=Default=7:803; Size=Small, Variant=outline, State=Disabled=7:808; Size=Small, Variant=ghost, State=Default=7:813; Size=Small, Variant=ghost, State=Disabled=7:818; Size=Small, Variant=destructive, State=Default=7:823; Size=Small, Variant=destructive, State=Disabled=7:828; Size=Default, Variant=default, State=Default=7:833; Size=Default, Variant=default, State=Disabled=7:838; Size=Default, Variant=secondary, State=Default=7:843; Size=Default, Variant=secondary, State=Disabled=7:848; Size=Default, Variant=outline, State=Default=7:853; Size=Default, Variant=outline, State=Disabled=7:858; Size=Default, Variant=ghost, State=Default=7:863; Size=Default, Variant=ghost, State=Disabled=7:868; Size=Default, Variant=destructive, State=Default=7:873; Size=Default, Variant=destructive, State=Disabled=7:878; Size=Driver, Variant=default, State=Default=7:883; Size=Driver, Variant=default, State=Disabled=7:888; Size=Driver, Variant=secondary, State=Default=7:893; Size=Driver, Variant=secondary, State=Disabled=7:898; Size=Driver, Variant=outline, State=Default=7:903; Size=Driver, Variant=outline, State=Disabled=7:908; Size=Driver, Variant=ghost, State=Default=7:913; Size=Driver, Variant=ghost, State=Disabled=7:918; Size=Driver, Variant=destructive, State=Default=7:923; Size=Driver, Variant=destructive, State=Disabled=7:928

### Section: Inputs (9:236, 1660x7558)
- **Input** set=9:329 variants=14 (first variant 280x36); props: Size=[Default, Driver]; State=[Default, Hover, Focus, Filled, Disabled, ReadOnly, Error]
  - variant ids: Size=Default, State=Default=9:237; Size=Default, State=Hover=9:243; Size=Default, State=Focus=9:249; Size=Default, State=Filled=9:255; Size=Default, State=Disabled=9:261; Size=Default, State=ReadOnly=9:267; Size=Default, State=Error=9:273; Size=Driver, State=Default=9:283; Size=Driver, State=Hover=9:289; Size=Driver, State=Focus=9:295; Size=Driver, State=Filled=9:301; Size=Driver, State=Disabled=9:307; Size=Driver, State=ReadOnly=9:313; Size=Driver, State=Error=9:319
- **Textarea** set=9:357 variants=8 (first variant 320x76); props: Rows=[3, 6]; State=[Default, Focus, Error, Disabled]
  - variant ids: Rows=3, State=Default=9:333; Rows=3, State=Focus=9:336; Rows=3, State=Error=9:339; Rows=3, State=Disabled=9:342; Rows=6, State=Default=9:345; Rows=6, State=Focus=9:348; Rows=6, State=Error=9:351; Rows=6, State=Disabled=9:354
- **Select** set=9:402 variants=6 (first variant 240x36); props: State=[Closed, Hover, Open, Focus, Disabled, Error]
  - variant ids: State=Closed=9:361; State=Hover=9:366; State=Open=9:371; State=Focus=9:387; State=Disabled=9:392; State=Error=9:397
- **Combobox** set=9:591 variants=8 (first variant 280x36); props: Mode=[Single, Multi]; State=[Closed, Open, Loading, Empty]
  - variant ids: Mode=Single, State=Closed=9:406; Mode=Single, State=Open=9:412; Mode=Single, State=Loading=9:434; Mode=Single, State=Empty=9:459; Mode=Multi, State=Closed=9:476; Mode=Multi, State=Open=9:492; Mode=Multi, State=Loading=9:529; Mode=Multi, State=Empty=9:564
- **FormField** set=9:633 variants=3 (first variant 280x84); props: State=[Default, Error, Disabled]
  - variant ids: State=Default=9:595; State=Error=9:605; State=Disabled=9:623
- **NumberStepper** set=9:749 variants=8 (first variant 148x58); props: Size=[Default, Driver]; State=[Default, Min, Max, Error]
  - variant ids: Size=Default, State=Default=9:637; Size=Default, State=Min=9:651; Size=Default, State=Max=9:665; Size=Default, State=Error=9:679; Size=Driver, State=Default=9:693; Size=Driver, State=Min=9:707; Size=Driver, State=Max=9:721; Size=Driver, State=Error=9:735
- **Checkbox** set=10:404 variants=12 (first variant 197x20); props: Checked=[Off, On, Indeterminate]; State=[Default, Focus, Disabled, Error]
  - variant ids: Checked=Off, State=Default=10:352; Checked=Off, State=Focus=10:355; Checked=Off, State=Disabled=10:358; Checked=Off, State=Error=10:361; Checked=On, State=Default=10:364; Checked=On, State=Focus=10:369; Checked=On, State=Disabled=10:374; Checked=On, State=Error=10:379; Checked=Indeterminate, State=Default=10:384; Checked=Indeterminate, State=Focus=10:389; Checked=Indeterminate, State=Disabled=10:394; Checked=Indeterminate, State=Error=10:399
- **Radio** set=10:429 variants=6 (first variant 164x20); props: Checked=[Off, On]; State=[Default, Focus, Disabled]
  - variant ids: Checked=Off, State=Default=10:408; Checked=Off, State=Focus=10:411; Checked=Off, State=Disabled=10:414; Checked=On, State=Default=10:417; Checked=On, State=Focus=10:421; Checked=On, State=Disabled=10:425
- **RadioCard** set=10:467 variants=3 (first variant 320x64); props: State=[Off, On, Disabled]
  - variant ids: State=Off=10:433; State=On=10:444; State=Disabled=10:456
- **Switch** set=10:509 variants=8 (first variant 163x20); props: Size=[sm, default]; State=[Off, On, Disabled, Locked]
  - variant ids: Size=sm, State=Off=10:471; Size=sm, State=On=10:475; Size=sm, State=Disabled=10:479; Size=sm, State=Locked=10:483; Size=default, State=Off=10:490; Size=default, State=On=10:494; Size=default, State=Disabled=10:498; Size=default, State=Locked=10:502
- **Slider** set=10:564 variants=6 (first variant 240x44); props: Type=[Single, Range]; State=[Default, Focus, Disabled]
  - variant ids: Type=Single, State=Default=10:513; Type=Single, State=Focus=10:521; Type=Single, State=Disabled=10:529; Type=Range, State=Default=10:537; Type=Range, State=Focus=10:546; Type=Range, State=Disabled=10:555
- **Toggle** set=10:589 variants=6 (first variant 65x36); props: Content=[Text, Icon]; State=[Off, On, Focus]
  - variant ids: Content=Text, State=Off=10:568; Content=Text, State=On=10:570; Content=Text, State=Focus=10:572; Content=Icon, State=Off=10:574; Content=Icon, State=On=10:579; Content=Icon, State=Focus=10:584
- **Calendar** set=10:777 variants=2 (first variant 262x282); props: Mode=[Single, Range]
  - variant ids: Mode=Single=10:593; Mode=Range=10:685
- **DatePicker** set=10:844 variants=9 (first variant 200x36); props: Type=[Single, Range, DateTime]; State=[Default, Filled, Error]
  - variant ids: Type=Single, State=Default=10:781; Type=Single, State=Filled=10:788; Type=Single, State=Error=10:795; Type=Range, State=Default=10:802; Type=Range, State=Filled=10:809; Type=Range, State=Error=10:816; Type=DateTime, State=Default=10:823; Type=DateTime, State=Filled=10:830; Type=DateTime, State=Error=10:837
- **FileUpload** set=10:908 variants=5 (first variant 360x118); props: State=[Empty, DragOver, Uploading, Done, Error]
  - variant ids: State=Empty=10:848; State=DragOver=10:856; State=Uploading=10:864; State=Done=10:880; State=Error=10:894

### Section: Feedback (11:457, 1460x5517)
- **Badge** set=11:466 variants=4 (first variant 48x20); props: Variant=[default, secondary, outline, destructive]
  - variant ids: Variant=default=11:458; Variant=secondary=11:460; Variant=outline=11:462; Variant=destructive=11:464
- **StatusChip** set=11:558 variants=14 (first variant 59x20); props: Tone=[neutral, info, progress, warning, success, danger, muted]; Size=[sm, md]
  - variant ids: Tone=neutral, Size=sm=11:470; Tone=info, Size=sm=11:475; Tone=progress, Size=sm=11:481; Tone=warning, Size=sm=11:492; Tone=success, Size=sm=11:497; Tone=danger, Size=sm=11:502; Tone=muted, Size=sm=11:508; Tone=neutral, Size=md=11:514; Tone=info, Size=md=11:519; Tone=progress, Size=md=11:525; Tone=warning, Size=md=11:536; Tone=success, Size=md=11:541; Tone=danger, Size=md=11:546; Tone=muted, Size=md=11:552
- **Alert** set=11:743 variants=10 (first variant 560x88); props: Tone=[info, success, warning, danger, neutral]; Layout=[Inline, Banner]
  - variant ids: Tone=info, Layout=Inline=11:562; Tone=success, Layout=Inline=11:583; Tone=warning, Layout=Inline=11:600; Tone=danger, Layout=Inline=11:618; Tone=neutral, Layout=Inline=11:636; Tone=info, Layout=Banner=11:654; Tone=success, Layout=Banner=11:672; Tone=warning, Layout=Banner=11:689; Tone=danger, Layout=Banner=11:707; Tone=neutral, Layout=Banner=11:725
- **Toast** set=11:857 variants=8 (first variant 356x68); props: Tone=[neutral, success, warning, danger]; Action=[No, Yes]
  - variant ids: Tone=neutral, Action=No=11:767; Tone=neutral, Action=Yes=11:775; Tone=success, Action=No=11:790; Tone=success, Action=Yes=11:797; Tone=warning, Action=No=11:811; Tone=warning, Action=Yes=11:819; Tone=danger, Action=No=11:834; Tone=danger, Action=Yes=11:842
- **Skeleton** set=11:886 variants=5 (first variant 240x52); props: Type=[Text, Row, Card, Chart, Map]
  - variant ids: Type=Text=11:861; Type=Row=11:865; Type=Card=11:871; Type=Chart=11:875; Type=Map=11:884
- **Progress** set=11:917 variants=4 (first variant 248x28); props: Value=[25, 60, 100, Steps]
  - variant ids: Value=25=11:890; Value=60=11:896; Value=100=11:902; Value=Steps=11:908
- **Spinner** set=11:943 variants=2 (first variant 103x20); props: Size=[16, 24]
  - variant ids: Size=16=11:921; Size=24=11:932
- **EmptyState** set=11:1006 variants=2 (first variant 480x296); props: Size=[Page, Inline]
  - variant ids: Size=Page=11:947; Size=Inline=11:978
- **ErrorState** set=11:1089 variants=4 (first variant 480x336); props: Type=[Error, NoPermission, Offline, NotFound]
  - variant ids: Type=Error=11:1014; Type=NoPermission=11:1038; Type=Offline=11:1052; Type=NotFound=11:1075

### Section: Data display (13:689, 2160x6180)
- **Card** set=13:759 variants=3 (first variant 360x231); props: State=[Default, Hover, Selected]
  - variant ids: State=Default=13:690; State=Hover=13:715; State=Selected=13:737
- **Tabs/Item** set=13:787 variants=6 (first variant 90x40); props: Style=[Line, Pill]; State=[Default, Active, Disabled]
  - variant ids: Style=Line, State=Default=13:763; Style=Line, State=Active=13:767; Style=Line, State=Disabled=13:771; Style=Pill, State=Default=13:775; Style=Pill, State=Active=13:779; Style=Pill, State=Disabled=13:783
- **Tabs** set=13:833 variants=2 (first variant 488x41); props: Style=[Line, Pill]
  - variant ids: Style=Line=13:791; Style=Pill=13:812
- **Table/HeaderCell** set=13:871 variants=6 (first variant 160x40); props: Sort=[None, Asc, Desc]; Align=[Left, Right]
  - variant ids: Sort=None, Align=Left=13:837; Sort=None, Align=Right=13:844; Sort=Asc, Align=Left=13:851; Sort=Asc, Align=Right=13:856; Sort=Desc, Align=Left=13:861; Sort=Desc, Align=Right=13:866
- **Table/Cell** set=13:925 variants=12 (first variant 160x48); props: Type=[Text, Mono, Number, Status, Actions, Checkbox]; Density=[Comfortable, Compact]
  - variant ids: Type=Text, Density=Comfortable=13:875; Type=Mono, Density=Comfortable=13:877; Type=Number, Density=Comfortable=13:879; Type=Status, Density=Comfortable=13:881; Type=Actions, Density=Comfortable=13:887; Type=Checkbox, Density=Comfortable=13:896; Type=Text, Density=Compact=13:900; Type=Mono, Density=Compact=13:902; Type=Number, Density=Compact=13:904; Type=Status, Density=Compact=13:906; Type=Actions, Density=Compact=13:912; Type=Checkbox, Density=Compact=13:921
- **Table/Row** set=13:1109 variants=8 (first variant 960x48); props: State=[Default, Hover, Selected, Loading]; Density=[Comfortable, Compact]
  - variant ids: State=Default, Density=Comfortable=13:929; State=Hover, Density=Comfortable=13:954; State=Selected, Density=Comfortable=13:979; State=Loading, Density=Comfortable=13:1004; State=Default, Density=Compact=13:1019; State=Hover, Density=Compact=13:1044; State=Selected, Density=Compact=13:1069; State=Loading, Density=Compact=13:1094
- **Pagination** set=13:1160 variants=2 (first variant 960x32); props: Type=[Simple, Full]
  - variant ids: Type=Simple=13:1113; Type=Full=13:1129
- **Avatar** set=13:1182 variants=6 (first variant 24x24); props: Size=[sm, md, lg]; Type=[Initials, Icon]
  - variant ids: Size=sm, Type=Initials=13:1164; Size=sm, Type=Icon=13:1166; Size=md, Type=Initials=13:1170; Size=md, Type=Icon=13:1172; Size=lg, Type=Initials=13:1176; Size=lg, Type=Icon=13:1178
- **Accordion** set=13:1198 variants=2 (first variant 560x53); props: State=[Closed, Open]
  - variant ids: State=Closed=13:1186; State=Open=13:1191
- **Separator** set=13:1206 variants=2 (first variant 240x1); props: Orientation=[Horizontal, Vertical]
  - variant ids: Orientation=Horizontal=13:1202; Orientation=Vertical=13:1204
- **Chart** set=14:1031 variants=5 (first variant 480x324); props: Type=[Line, Bar, Stacked, Donut, Empty]
  - variant ids: Type=Line=14:881; Type=Bar=14:911; Type=Stacked=14:942; Type=Donut=14:991; Type=Empty=14:1021
- **KpiCard** set=14:1104 variants=5 (first variant 264x122); props: State=[Up, Down, Loading, NoData, Error]
  - variant ids: State=Up=14:1035; State=Down=14:1049; State=Loading=14:1063; State=NoData=14:1072; State=Error=14:1081

### Section: Overlays (16:908, 3560x5846)
- **Dialog** set=16:1127 variants=4 (first variant 400x380); props: Size=[sm, md, lg, xl]
  - variant ids: Size=sm=16:909; Size=md=16:971; Size=lg=16:1023; Size=xl=16:1075
- **AlertDialog** set=16:1184 variants=2 (first variant 440x180); props: Type=[Default, Destructive]
  - variant ids: Type=Default=16:1131; Type=Destructive=16:1156
- **Sheet** set=16:1338 variants=5 (first variant 400x720); props: Side=[Right, Left, Bottom]; Width=[400, 560, 720, 320, 1024]
  - variant ids: Side=Right, Width=400=16:1188; Side=Right, Width=560=16:1218; Side=Right, Width=720=16:1248; Side=Left, Width=320=16:1278; Side=Bottom, Width=1024=16:1308
- **Drawer** set=16:1459 variants=2 (first variant 390x427); props: State=[Open, Dragging]
  - variant ids: State=Open=16:1342; State=Dragging=16:1402
- **Popover** set=16:1468 variants=2 (first variant 288x94); props: Type=[Default, WithTitle]
  - variant ids: Type=Default=16:1463; Type=WithTitle=16:1465
- **HoverCard** set=16:1488 variants=1 (first variant 320x104); props: Type=[Company]
  - variant ids: Type=Company=16:1472
- **Tooltip** set=16:1508 variants=4 (first variant 157x34); props: Side=[Top, Bottom, Left, Right]
  - variant ids: Side=Top=16:1492; Side=Bottom=16:1496; Side=Left=16:1500; Side=Right=16:1504
- **DropdownMenu** set=16:1594 variants=2 (first variant 224x188); props: Type=[Actions, User]
  - variant ids: Type=Actions=16:1512; Type=User=16:1549
- **Command** set=16:1682 variants=3 (first variant 560x309); props: State=[Results, Loading, Empty]
  - variant ids: State=Results=16:1598; State=Loading=16:1643; State=Empty=16:1667

### Section: Navigation (17:1199, 3560x4988)
- **Sidebar/Item** set=17:1260 variants=8 (first variant 232x36); props: Mode=[Expanded, Collapsed]; State=[Default, Hover, Active, Disabled]
  - variant ids: Mode=Expanded, State=Default=17:1200; Mode=Expanded, State=Hover=17:1209; Mode=Expanded, State=Active=17:1218; Mode=Expanded, State=Disabled=17:1227; Mode=Collapsed, State=Default=17:1236; Mode=Collapsed, State=Hover=17:1242; Mode=Collapsed, State=Active=17:1248; Mode=Collapsed, State=Disabled=17:1254
- **Sidebar** set=17:2462 variants=12 (first variant 256x900); props: Mode=[Expanded, Collapsed]; Workspace=[buyer, seller, warehouse, logistics, platform, company]
  - variant ids: Mode=Expanded, Workspace=buyer=17:1264; Mode=Expanded, Workspace=seller=17:1403; Mode=Expanded, Workspace=warehouse=17:1513; Mode=Expanded, Workspace=logistics=17:1637; Mode=Expanded, Workspace=platform=17:1753; Mode=Expanded, Workspace=company=17:1860; Mode=Collapsed, Workspace=buyer=17:1974; Mode=Collapsed, Workspace=seller=17:2071; Mode=Collapsed, Workspace=warehouse=17:2145; Mode=Collapsed, Workspace=logistics=17:2233; Mode=Collapsed, Workspace=platform=17:2313; Mode=Collapsed, Workspace=company=17:2384
- **Breadcrumb** set=17:2488 variants=2 (first variant 306x20); props: Type=[Default, WithDropdown]
  - variant ids: Type=Default=17:2466; Type=WithDropdown=17:2474
- **Topbar** set=17:2594 variants=2 (first variant 1184x56); props: Sidebar=[Default, Collapsed]
  - variant ids: Sidebar=Default=17:2492; Sidebar=Collapsed=17:2543
- **PageHeader** set=17:2677 variants=2 (first variant 1120x58); props: Type=[List, Detail]
  - variant ids: Type=List=17:2598; Type=Detail=17:2628
- **FilterBar** set=17:2833 variants=2 (first variant 1120x36); props: State=[Default, Active]
  - variant ids: State=Default=17:2681; State=Active=17:2749
- **WizardStepper/Step** set=17:2865 variants=4 (first variant 131x36); props: State=[Done, Current, Todo, Error]
  - variant ids: State=Done=17:2837; State=Current=17:2844; State=Todo=17:2850; State=Error=17:2856
- **WizardStepper** set=17:2956 variants=3 (first variant 1120x36); props: Steps=[3, 4, 5]
  - variant ids: Steps=3=17:2869; Steps=4=17:2891; Steps=5=17:2920
- **MobileHeader** set=17:3008 variants=2 (first variant 390x56); props: Network=[Online, Offline]
  - variant ids: Network=Online=17:2960; Network=Offline=17:2979
- **MobileBottomBar** set=17:3039 variants=2 (first variant 390x72); props: Type=[Single, Split]
  - variant ids: Type=Single=17:3012; Type=Split=17:3024

### Section: Domain · Orders (18:2122, 1460x5765)
- **Money** set=18:2154 variants=6 (first variant 81x38); props: Format=[Net, Gross, Breakdown, DeltaUp, DeltaDown, Hidden]
  - variant ids: Format=Net=18:2123; Format=Gross=18:2126; Format=Breakdown=18:2129; Format=DeltaUp=18:2133; Format=DeltaDown=18:2140; Format=Hidden=18:2147
- **PriceSourceTag** set=18:2190 variants=5 (first variant 119x20); props: Source=[umowa, cennik, prog, bazowa, przetarg]
  - variant ids: Source=umowa=18:2158; Source=cennik=18:2166; Source=prog=18:2171; Source=bazowa=18:2177; Source=przetarg=18:2182
- **TierBadge** set=18:2329 variants=15 (first variant 98x22); props: Scale=[buyer, kyb, delivery, seller, margin]; Level=[Good, Mid, Bad]
  - variant ids: Scale=buyer, Level=Good=18:2194; Scale=buyer, Level=Mid=18:2203; Scale=buyer, Level=Bad=18:2212; Scale=kyb, Level=Good=18:2221; Scale=kyb, Level=Mid=18:2230; Scale=kyb, Level=Bad=18:2239; Scale=delivery, Level=Good=18:2248; Scale=delivery, Level=Mid=18:2257; Scale=delivery, Level=Bad=18:2266; Scale=seller, Level=Good=18:2275; Scale=seller, Level=Mid=18:2283; Scale=seller, Level=Bad=18:2291; Scale=margin, Level=Good=18:2299; Scale=margin, Level=Mid=18:2309; Scale=margin, Level=Bad=18:2319
- **OfferRow** set=18:2487 variants=4 (first variant 960x65); props: State=[Default, Hover, Provisional, Inactive]
  - variant ids: State=Default=18:2333; State=Hover=18:2371; State=Provisional=18:2406; State=Inactive=18:2449
- **TierPriceTable** set=18:2672 variants=3 (first variant 360x156); props: Mode=[Read, Edit, Error]
  - variant ids: Mode=Read=18:2492; Mode=Edit=18:2506; Mode=Error=18:2585
- **MarginMeter** set=18:2722 variants=4 (first variant 280x56); props: Level=[Good, Low, Below, Override]
  - variant ids: Level=Good=18:2676; Level=Low=18:2686; Level=Below=18:2696; Level=Override=18:2706
- **QuoteBreakdown** set=18:2762 variants=2 (first variant 360x179); props: Mode=[Normal, Fallback]
  - variant ids: Mode=Normal=18:2726; Mode=Fallback=18:2741
- **DeliveryWindowOption** set=18:2796 variants=3 (first variant 180x118); props: State=[Default, Selected, Unavailable]
  - variant ids: State=Default=18:2766; State=Selected=18:2779; State=Unavailable=18:2792
- **OrderTimeline/Step** set=18:2834 variants=4 (first variant 320x56); props: State=[Done, Current, Future, Failed]
  - variant ids: State=Done=18:2800; State=Current=18:2809; State=Future=18:2817; State=Failed=18:2824
- **OrderTimeline** set=18:2904 variants=2 (first variant 320x264); props: Orientation=[Vertical, Horizontal]
  - variant ids: Orientation=Vertical=18:2838; Orientation=Horizontal=18:2879
- **CountdownTimer** set=18:2932 variants=3 (first variant 301x34); props: State=[Normal, Warning, Overdue]
  - variant ids: State=Normal=18:2908; State=Warning=18:2914; State=Overdue=18:2922
- **DocumentNumber** set=18:2993 variants=6 (first variant 177x24); props: Type=[ZAM, PZ, WZ, MM, FV, CMR]
  - variant ids: Type=ZAM=18:2936; Type=PZ=18:2946; Type=WZ=18:2955; Type=MM=18:2964; Type=FV=18:2973; Type=CMR=18:2982

### Section: Domain · Logistics (19:2481, 1760x6470)
- **MapPanel** set=19:2703 variants=5 (first variant 722x442); props: Mode=[Routes, Vehicles, Single, Loading, TilesUnavailable]
  - variant ids: Mode=Routes=19:2482; Mode=Vehicles=19:2551; Mode=Single=19:2610; Mode=Loading=19:2655; Mode=TilesUnavailable=19:2675
- **RouteLegendItem** set=19:2799 variants=10 (first variant 240x48); props: Route=[1, 2, 3, 4, 5, 6, 7, 8]; State=[Default, Highlighted, Hidden]
  - variant ids: Route=1, State=Default=19:2707; Route=1, State=Highlighted=19:2716; Route=1, State=Hidden=19:2725; Route=2, State=Default=19:2736; Route=3, State=Default=19:2745; Route=4, State=Default=19:2754; Route=5, State=Default=19:2763; Route=6, State=Default=19:2772; Route=7, State=Default=19:2781; Route=8, State=Default=19:2790
- **LoadBar** set=19:2899 variants=12 (first variant 220x28); props: Metric=[Weight, Pallets, LDM, Volume]; Level=[Normal, High, Over]
  - variant ids: Metric=Weight, Level=Normal=19:2803; Metric=Pallets, Level=Normal=19:2809; Metric=LDM, Level=Normal=19:2815; Metric=Volume, Level=Normal=19:2821; Metric=Weight, Level=High=19:2827; Metric=Pallets, Level=High=19:2833; Metric=LDM, Level=High=19:2839; Metric=Volume, Level=High=19:2845; Metric=Weight, Level=Over=19:2851; Metric=Pallets, Level=Over=19:2863; Metric=LDM, Level=Over=19:2875; Metric=Volume, Level=Over=19:2887
- **TruckLoadPlan** set=19:3062 variants=3 (first variant 413x148); props: Vehicle=[VAN, TRUCK, SEMI]
  - variant ids: Vehicle=VAN=19:2903; Vehicle=TRUCK=19:2931; Vehicle=SEMI=19:2979
- **StopCard** set=19:3237 variants=8 (first variant 358x172); props: Type=[Pickup, Delivery]; State=[Current, Upcoming, Done, Failed]
  - variant ids: Type=Pickup, State=Current=19:3066; Type=Pickup, State=Upcoming=19:3109; Type=Pickup, State=Done=19:3123; Type=Pickup, State=Failed=19:3137; Type=Delivery, State=Current=19:3153; Type=Delivery, State=Upcoming=19:3193; Type=Delivery, State=Done=19:3207; Type=Delivery, State=Failed=19:3221
- **OfflineBanner** set=19:3269 variants=3 (first variant 390x57); props: State=[Offline, Syncing, Synced]
  - variant ids: State=Offline=19:3241; State=Syncing=19:3253; State=Synced=19:3262
- **SignaturePad** set=19:3317 variants=2 (first variant 358x264); props: State=[Empty, Signed]
  - variant ids: State=Empty=19:3273; State=Signed=19:3295
- **PhotoCapture** set=19:3367 variants=3 (first variant 358x108); props: State=[Empty, Captured, Uploading]
  - variant ids: State=Empty=19:3321; State=Captured=19:3329; State=Uploading=19:3347
- **ScannerView** set=19:3419 variants=4 (first variant 358x300); props: State=[Scanning, Success, Error, PermissionDenied]
  - variant ids: State=Scanning=19:3371; State=Success=19:3385; State=Error=19:3393; State=PermissionDenied=19:3402

### Section: Domain · Warehouse (21:2708, 1760x2662)
- **DockTimeline** set=21:2822 variants=1 (first variant 986x226); props: View=[Day]
  - variant ids: View=Day=21:2709
- **HuScanList** set=21:2944 variants=2 (first variant 560x332); props: Platform=[Desktop, Mobile]
  - variant ids: Platform=Desktop=21:2826; Platform=Mobile=21:2885
- **BatchTraceGraph** set=21:3062 variants=2 (first variant 758x228); props: Direction=[Forward, Backward]
  - variant ids: Direction=Forward=21:2948; Direction=Backward=21:3009
- **CostAllocationTable** set=21:3191 variants=2 (first variant 640x226); props: State=[Match, Mismatch]
  - variant ids: State=Match=21:3066; State=Mismatch=21:3128

### Section: Domain · RFQ (21:3195, 1760x2012)
- **ComparisonMatrix/Cell** set=21:3252 variants=6 (first variant 180x78); props: State=[Default, Best, Partial, Substitute, Expired, Shortlisted]
  - variant ids: State=Default=21:3196; State=Best=21:3205; State=Partial=21:3217; State=Substitute=21:3226; State=Expired=21:3237; State=Shortlisted=21:3241
- **ComparisonMatrix** set=21:3439 variants=2 (first variant 762x178); props: Mode=[Total, PerItem]
  - variant ids: Mode=Total=21:3256; Mode=PerItem=21:3316
- **AwardAllocationRow** set=21:3497 variants=3 (first variant 960x64); props: Type=[Catalog, FreeText, Unmapped]
  - variant ids: Type=Catalog=21:3443; Type=FreeText=21:3455; Type=Unmapped=21:3473

### Section: Domain · KYB & Platform (22:2958, 1560x4729)
- **RegistryCheckCard** set=22:3062 variants=4 (first variant 320x140); props: State=[OK, Mismatch, Unavailable, Pending]
  - variant ids: State=OK=22:2959; State=Mismatch=22:2980; State=Unavailable=22:3005; State=Pending=22:3033
- **RiskFactorList** set=22:3106 variants=2 (first variant 400x210); props: Type=[Buyer, KYB]
  - variant ids: Type=Buyer=22:3066; Type=KYB=22:3086
- **DocumentChecklist** set=22:3224 variants=2 (first variant 520x245); props: Type=[KYB, Onboarding]
  - variant ids: Type=KYB=22:3110; Type=Onboarding=22:3169
- **ImportReport** set=22:3370 variants=4 (first variant 560x140); props: State=[Running, Done, WithErrors, Failed]
  - variant ids: State=Running=22:3228; State=Done=22:3261; State=WithErrors=22:3286; State=Failed=22:3338
- **WebhookDeliveryRow** set=22:3437 variants=3 (first variant 960x53); props: State=[Success, Retrying, Failed]
  - variant ids: State=Success=22:3374; State=Retrying=22:3394; State=Failed=22:3415
- **NotificationItem** set=22:3500 variants=6 (first variant 400x62); props: State=[Unread, Read]; Category=[Order, Payment, Risk]
  - variant ids: State=Unread, Category=Order=22:3441; State=Unread, Category=Payment=22:3452; State=Unread, Category=Risk=22:3462; State=Read, Category=Order=22:3472; State=Read, Category=Payment=22:3482; State=Read, Category=Risk=22:3491
- **WorkspaceCard** set=22:3634 variants=9 (first variant 280x194); props: Workspace=[buyer, seller, warehouse, logistics, driver, platform, company]; State=[Default, Hover, Disabled]
  - variant ids: Workspace=buyer, State=Default=22:3504; Workspace=seller, State=Default=22:3519; Workspace=warehouse, State=Default=22:3533; Workspace=logistics, State=Default=22:3548; Workspace=driver, State=Default=22:3562; Workspace=platform, State=Default=22:3578; Workspace=company, State=Default=22:3591; Workspace=buyer, State=Hover=22:3607; Workspace=buyer, State=Disabled=22:3622

## Page 1:4 Patterns
No component sets on this page — only page templates (instances of Components). Each section = `doc · PAT-xx` frame + 1440x900 example frames.

| Pattern | section | example frames |
|---|---|---|
| PAT-01 App shell (desktop) | 25:317 | Shell/Desktop · Zakupy 25:28, · Sprzedaż 25:321, · Magazyn 25:523, · Logistyka 25:753, · Platforma 25:965, · Firma 25:1163 (Sidebar 256 + main[Topbar 56 + content(PageHeader + slot 1120x698)]) |
| PAT-02 List page | 25:1968 | List page · Zamówienia 25:1369 (PageHeader, FilterBar, table: header-row w/ select-all Checkbox + Table/HeaderCell ×5 + actions col, Table/Row ×8, Pagination) |
| PAT-03 Detail page | 25:2407 | Detail page · Zamówienie 25:1972 (PageHeader, Tabs, main-column 736 [Alert, items-card w/ DocumentNumber], side-column 360 [payment-card w/ CountdownTimer + Button, timeline-card w/ OrderTimeline, QuoteBreakdown]) |
| PAT-04 Wizard | 26:2683 | Wizard · Nowe zamówienie 26:2322 (title, WizardStepper, form 736 [Input, DeliveryWindowOption ×4, RadioCard ×2, Textarea], summary 360, sticky action-bar 69h: Wstecz / Zapisz szkic / Dalej) |
| PAT-05 Dashboard | 26:3020 | Dashboard · Sprzedaż 26:2687 (PageHeader, KpiCard ×4 (262 wide), Chart ×2 (548), attention list rows w/ StatusChip + label + Button) |
| PAT-06 Settings | 26:3246 | Settings · Firma 26:3024 (settings-nav 220 ×7 items, card sections w/ Switch rows, footer Anuluj / Zapisz zmiany) |
| PAT-07 Auth | 27:3240 | Auth · Logowanie 27:3127 (brand-panel 640 w/ Brand/Logo + hero + 3 stats; form-panel 800 w/ 400-wide form: FormField ×2, Checkbox + link, primary Button 40h, divider "lub", Microsoft Entra ID button, Zarejestruj firmę link) |
| PAT-08 Driver mobile | 27:3414 | Driver · Trasa dnia 27:3244, Driver · Potwierdzenie doręczenia 27:3418 (390x844: status-bar 44, MobileHeader, OfflineBanner, StopCard list, MobileBottomBar; PhotoCapture + SignaturePad) |
| PAT-09 State templates | 28:3649 | State · Loading 28:3283 (Table/Row skeletons), · Empty 28:3653 (EmptyState 480x296 centered), · Error 28:3845 (ErrorState), · NoPermission 28:4040 |
| PAT-10 Dialog overlay | 28:4285 | DLG-000 Form dialog (overlay frame) 28:4218 (Dialog 560x360 centered at 440,270), DLG-000 Confirm dialog 28:4289 (AlertDialog 440x200), Preview · Form dialog nad listą 28:4318 (list page + overlay frame), Preview · Sheet nad listą 28:4347 (list + Scrim + Sheet 560x900 right) |

Key convention (PAT-10): every DLG/DRW frame in screen pages is a full clone of its parent base screen + `Scrim` rectangle (1440xH, --overlay) + a detached `Dialog`/`AlertDialog`/`Sheet`/`Drawer` frame. Port these as overlays on the base route, not as separate pages.

## Screen index (base frames + variant ids) — pages 1:5…1:13

### 1:5 00 Auth & Shell
- SCR-001 Strona startowa `62:28` 1440x969
- SCR-005 Rejestracja firmy `62:246` 1440x1000 — variants: dark=124:28, X1=131:277, X2=131:393
- SCR-006 Rejestracja przyjęta `62:404` 1440x900
- SCR-002 Przekierowanie do logowania `62:533` 1440x900 — variants: dark=123:28, X1=131:28
- DLG-010 Podgląd dokumentu PDF `95:6462` 1440x1048 [overlay Dialog 720x716] — variants: L1=131:2145, X1=131:2447
- SCR-008 Ustaw hasło (zaproszenie) `103:20920` 1440x900 — variants: X1=131:492
- SCR-004 Kończenie logowania `103:21012` 1440x900 — variants: dark=123:70, X1=131:209
- SCR-007 Wybór przestrzeni roboczej `103:21107` 1440x900 — variants: dark=124:75
- SCR-009 Szkielet aplikacji `103:21197` 1440x900 — variants: dark=124:92, S1=131:557, S2=131:867, S3=131:1055, S4=131:1243
- DRW-001 Panel powiadomień `103:21410` 1440x900 [overlay Sheet 420x900] — variants: E1=131:1902
- DLG-001 Sesja wkrótce wygaśnie `115:2665` 1440x900 [overlay Dialog 400x272]
- SCR-010 Brak uprawnień `103:21692` 1440x900 — variants: dark=124:116
- SCR-014 Centrum powiadomień `103:21888` 1440x900 — variants: E1=131:1439
- SCR-015 Ustawienia powiadomień `103:22146` 1440x900
- SCR-003 Logowanie (motyw Keycloak) `115:1904` 1440x900 — variants: dark=123:41, X1=131:81, S1=131:142
- SCR-011 Nie znaleziono `116:3225` 1440x900
- SCR-012 Usługa niedostępna `116:3379` 1440x900
- SCR-016 Mój profil `115:2404` 1440x900
- DLG-002 Eksport danych osobowych `117:3208` 1440x900 [overlay Dialog 560x466]
- DLG-011 Potwierdzenie operacji `115:2902` 1440x900 [overlay Dialog 400x354]
- DLG-012 Niezapisane zmiany `116:3556` 1440x1080 [overlay Dialog 560x194]

### 1:6 01 Zakupy (Buyer)
- SCR-102 Katalog produktów `36:3915` 1440x900 — variants: dark=124:125, tablet=126:28, E1=131:3219
- DLG-101 Dodaj do koszyka `36:5160` 1440x900 [overlay Dialog 560x543] — variants: X1=131:4320
- SCR-105 Zamówienie (checkout) `61:11693` 1440x1064 — variants: dark=124:434, tablet=127:28, L1=131:5152, X1=131:5429, X2=131:5692, X3=131:5947, X4=131:7768, S1=131:8023
- DLG-102 Koszt dostawy — szczegóły `61:12069` 1440x1064 [overlay Dialog 560x536] — variants: S1=131:8278
- DLG-103 Cena dostawy się zmieniła `61:13449` 1440x1064 [overlay AlertDialog 440x220]
- SCR-104 Koszyk `36:5408` 1440x900 — variants: dark=124:347, tablet=126:1242, E1=131:4640, S1=131:4904
- SCR-106 Zamówienia złożone `37:1883` 1440x900 — variants: dark=124:536, tablet=127:703, S1=131:8542, S2=131:8785
- DLG-108 Opłać zamówienie `37:2249` 1440x900 [overlay Dialog 560x559] — variants: X1=132:965, X2=132:1214
- SCR-111 Stripe Checkout (test) `37:2468` 1440x900 — variants: dark=124:3278, tablet=127:3208
- SCR-112 Wynik płatności `37:2566` 1440x900 — variants: dark=124:3317, tablet=127:3286, L1=132:1455, S1=132:1655, X1=132:1839, S2=132:2025
- SCR-108 Zamówienie — szczegóły `39:3719` 1440x1048 — variants: dark=124:2970, tablet=127:1672, S1=131:9345, S2=131:9618, S3=131:9891, S4=131:10164, S5=131:10437
- DLG-105 Potwierdź odbiór `39:4154` 1440x1048 [overlay AlertDialog 440x200]
- DLG-107 Potwierdzenie doręczenia (PoD) `92:8983` 1440x1048 [overlay Dialog 720x634]
- DLG-106 Zgłoś spór `92:9474` 1440x1048 [overlay Dialog 720x548] — variants: X1=131:10972, X2=131:11257
- DLG-104 Anuluj zamówienie `121:68020` 1440x1048 [overlay Dialog 560x432] — variants: X1=131:10710
- DRW-101 Śledzenie przesyłki `121:70363` 1440x1048 [overlay Sheet 440x1048] — variants: S1=131:11535, S2=131:11856
- SCR-113 Zapytania ofertowe `46:2940` 1440x900 — variants: dark=124:3342, tablet=127:3584, E1=132:2203
- SCR-115 Nowe zapytanie — pozycje `48:4331` 1440x900 — variants: dark=124:3524, tablet=127:4636, E1=132:2848, X1=132:3122
- DLG-110 Dodaj z katalogu `49:5188` 1440x900 [overlay Dialog 560x655] — variants: E1=132:3380
- DLG-111 Pozycja opisowa `49:5666` 1440x900 [overlay Dialog 560x552] — variants: X1=132:3652
- DLG-112 Import pozycji z CSV `121:68465` 1440x900 [overlay Dialog 720x534] — variants: X1=132:3878
- SCR-117 Nowe zapytanie — podsumowanie `49:6125` 1440x900 — variants: dark=124:3664, tablet=127:5647, X1=132:4383
- SCR-114 Nowe zapytanie — parametry `61:12473` 1440x1080 — variants: dark=124:3416, tablet=127:4132, X1=132:2538
- SCR-116 Nowe zapytanie — sprzedawcy `61:12890` 1440x984 — variants: dark=124:3592, tablet=127:5101, S1=132:4129
- SCR-118 Zapytanie — przebieg `50:5483` 1440x1040 — variants: dark=124:6448, tablet=127:6077, S1=132:4662, S2=132:4921, S3=132:7608, S4=132:7868, S5=132:8127
- DLG-113 Anuluj zapytanie `121:69011` 1440x1040 [overlay Dialog 560x458]
- DLG-114 Pytanie sprzedawcy `121:69507` 1440x1040 [overlay Dialog 560x410]
- SCR-119 Porównanie ofert `52:7587` 1440x1056 — variants: dark=124:6555, tablet=127:6614, E1=132:8387, S1=132:8689, S2=132:8983
- DRW-103 Oferta sprzedawcy — szczegóły `52:8100` 1440x1056 [overlay Sheet 560x1056]
- DLG-115 Kontrpropozycja `52:8653` 1440x1056 [overlay Dialog 560x566] — variants: X1=132:9571
- DRW-102 Wagi oceny `121:70868` 1440x1056 [overlay Sheet 420x1056] — variants: X1=132:9277
- SCR-120 Przydział zapytania `54:7564` 1440x900 — variants: dark=124:6687, tablet=127:7163, X1=132:9864, X2=132:10084, X3=132:10304, X4=132:10524
- DLG-117 Potwierdź przydział `54:7888` 1440x900 [overlay Dialog 560x450]
- DLG-116 Nowa wycena dostawy `121:69983` 1440x900 [overlay Dialog 560x407]
- SCR-121 Przydział zakończony `50:8328` 1440x900 — variants: dark=124:6754, tablet=127:7573, S1=132:10744, S2=132:10948
- SCR-109 Faktury `93:9302` 1440x900 — variants: dark=124:3078, tablet=127:2191, E1=131:12161
- SCR-110 Faktura — szczegóły `92:8157` 1440x900 — variants: dark=124:3162, tablet=127:2765, S1=131:12449, S2=132:28, S3=132:419, S4=132:696
- DLG-109 Dane do przelewu `92:8575` 1440x900 [overlay Dialog 560x438]
- SCR-123 Spór — szczegóły `93:9855` 1440x960 — variants: S1=132:11356, S2=132:11606, S3=132:11856, S4=132:12105, S5=132:12354
- SCR-101 Pulpit zakupów `103:9288` 1440x936 — variants: E1=131:2733, S1=131:2980
- SCR-103 Karta produktu `105:9936` 1440x900 — variants: dark=124:274, tablet=126:821, E1=131:3634, S1=131:3868, S2=131:4094
- SCR-107 Zamówienia `121:66591` 1440x900 — variants: dark=124:618, tablet=127:1139, E1=131:9028
- SCR-122 Spory `121:67044` 1440x900 — variants: E1=132:11152
- SCR-124 Umowy cenowe `121:67324` 1440x900 — variants: E1=132:14965
- SCR-125 Finanse (zakupy) `121:67625` 1440x900 — variants: S1=132:15172

### 1:7 02 Sprzedaż (Seller)
- SCR-217 Zapytania dla mnie `56:1714` 1440x900 — variants: dark=124:10273, tablet=127:12123, E1=132:25535
- SCR-218 Zapytanie — szczegóły `56:2211` 1440x900 — variants: dark=124:10337, tablet=127:12616, S1=132:25784
- DLG-211 Pytanie do kupującego `118:11175` 1440x900 [overlay Dialog 560x422]
- SCR-219 Formularz oferty `55:1038` 1440x1000 — variants: dark=124:10431, tablet=127:12992, X1=132:27596, X2=132:27832, X3=132:28068
- DLG-212 Zamiennik `55:1416` 1440x1000 [overlay Dialog 720x593]
- SCR-220 Moje oferty w zapytaniach `55:1854` 1440x900 — variants: dark=124:10524, tablet=127:13405, E1=132:28304, S1=132:28513
- DLG-213 Wycofaj ofertę `118:11519` 1440x900 [overlay Dialog 560x302]
- SCR-221 Odpowiedź na kontrpropozycję `55:2249` 1440x900 — variants: dark=124:10580, tablet=127:13812, X1=132:28714, X2=132:28930, S1=132:29146
- SCR-202 Moje oferty `58:1714` 1440x900 — variants: dark=124:6797, tablet=127:7958, E1=132:15887, S1=132:16148
- DLG-203 Wstrzymaj lub archiwizuj ofertę `118:9823` 1440x900 [overlay Dialog 560x394]
- SCR-206 Nowy produkt — wyszukaj `58:2321` 1440x900 — variants: dark=124:6952, tablet=127:8983, S1=132:18392, S2=132:18592, E1=132:18792
- DLG-207 Skaner kodów `94:5934` 1440x900 [overlay Dialog 560x626] — variants: X1=132:22008, S1=132:22192
- SCR-207 Nowy produkt — oferta do istniejącego `59:3990` 1440x900 — variants: dark=124:7006, tablet=127:9318, X1=132:19000
- SCR-208 Nowy produkt — zgłoszenie `59:4322` 1440x1072 — variants: dark=124:7085, tablet=127:9691, X1=132:19240, X2=132:21452, X3=132:21730
- DRW-201 Podobne produkty `59:4718` 1440x1072 [overlay Sheet 560x1072]
- DLG-206 Produkt z tym GTIN już istnieje `118:10363` 1440x1072 [overlay Dialog 560x302]
- SCR-209 Nowy produkt — ceny `61:3990` 1440x992 — variants: dark=124:7190, tablet=127:10131, X1=132:22373, S1=132:22602
- SCR-210 Nowy produkt — stany `59:5520` 1440x900 — variants: dark=124:9980, tablet=127:10577, X1=132:22831
- SCR-211 Nowy produkt — podsumowanie `59:5807` 1440x900 — variants: dark=124:10022, tablet=127:10892, S1=132:23036, S2=132:23273, S3=132:23511
- SCR-212 Zgłoszenia produktów `58:4821` 1440x900 — variants: E1=132:23749, S1=132:23951
- SCR-214 Zamówienie sprzedaży — szczegóły `70:3990` 1440x1000 — variants: dark=124:10166, tablet=127:11690, S1=132:24400, S2=132:24650, S3=132:24900
- DLG-209 Odpowiedź na spór `94:5480` 1440x1000 [overlay Dialog 720x664]
- DLG-208 Anuluj zamówienie (sprzedawca) `118:10760` 1440x1000 [overlay Dialog 560x458]
- SCR-223 Rentowność zamówienia `70:4455` 1440x900 — variants: dark=124:13133, tablet=127:14597, S1=132:29834
- SCR-226 Finanse sprzedawcy `94:4514` 1440x900 — variants: E1=132:30441
- DLG-214 Zarejestruj przelew `94:4984` 1440x900 [overlay Dialog 560x628] — variants: X1=132:30660
- SCR-201 Pulpit sprzedaży `102:9823` 1440x936 — variants: S1=132:15392, S2=132:15668
- SCR-222 Rentowność `102:10263` 1440x1000 — variants: dark=124:10655, tablet=127:14153, E1=132:29362, S1=132:29602
- SCR-227 Ocena sprzedawcy `102:10688` 1440x900 — variants: S1=132:30887, S2=132:31112, S3=132:31337
- SCR-224 Analiza ABC/XYZ `102:10934` 1440x900 — variants: E1=132:30044
- SCR-203 Oferta — szczegóły `102:11333` 1440x900 — variants: dark=124:6873, tablet=127:8611, X1=132:16401, S1=132:16614, X2=132:16827
- DLG-201 Progi cenowe `102:11667` 1440x900 [overlay Dialog 560x646] — variants: X1=132:17040
- DLG-202 Nadpisanie marży `102:12131` 1440x900 [overlay Dialog 560x592] — variants: S1=132:17360
- SCR-204 Cenniki `102:12506` 1440x900 — variants: E1=132:17588
- DLG-204 Cennik `102:12847` 1440x900 [overlay Dialog 720x616] — variants: X1=132:17788
- SCR-205 Reguły narzutu `102:13294` 1440x900 — variants: E1=132:18010
- DLG-205 Reguła narzutu `102:13578` 1440x900 [overlay Dialog 560x544] — variants: X1=132:18200
- SCR-215 Umowy cenowe `102:13915` 1440x900 — variants: E1=132:25150
- DLG-210 Umowa cenowa `102:14211` 1440x900 [overlay Dialog 560x486] — variants: X1=132:25339
- SCR-213 Zamówienia sprzedaży `118:8873` 1440x900 — variants: dark=124:10096, tablet=127:11248, E1=132:24145
- SCR-216 Umowa — szczegóły `118:9324` 1440x900
- SCR-225 Prognoza popytu `118:9641` 1440x900 — variants: S1=132:30284

### 1:8 03 Magazyn (Warehouse)
- SCR-316 Do realizacji `44:4749` 1440x900 — variants: dark=124:13719, tablet=127:18167, E1=132:41612, S1=132:41850
- SCR-317 Kompletacja zamówienia `44:5185` 1440x900 — variants: dark=124:13793, tablet=127:18624, S1=132:42080, S2=132:42351
- DLG-314 Potwierdź gotowość `44:5668` 1440x900 [overlay Dialog 400x346]
- DLG-313 Zmień partię `69:4256` 1440x900 [overlay Dialog 560x620]
- SCR-306 Dokumenty magazynowe `67:1004` 1440x900 — variants: dark=124:13406, tablet=127:16599, E1=132:34912
- SCR-307 Przyjęcie zewnętrzne (PZ) `68:1511` 1440x1072 — variants: dark=124:13497, tablet=127:17116, X1=132:35202, X2=132:35469
- DLG-305 Pozycja PZ `68:2033` 1440x1072 [overlay Dialog 560x482]
- DLG-306 Koszt dodatkowy `68:2593` 1440x1072 [overlay Dialog 720x586]
- DLG-307 Zatwierdź dokument `68:3171` 1440x1072 [overlay AlertDialog 440x220] — variants: X1=132:35736
- SCR-310 Dokument — szczegóły `68:3627` 1440x900 — variants: dark=124:13616, tablet=127:17657, S1=132:36480, S2=132:36731
- SCR-309 Korekta kosztu (PZK) `68:4811` 1440x900 — variants: S1=132:36253
- SCR-304 Partia — śledzenie `69:4744` 1440x1024 — variants: dark=124:13339, tablet=127:16079, S1=132:34482, S2=132:34697
- DLG-303 Zablokuj partię `119:8872` 1440x1024 [overlay Dialog 560x606]
- DLG-304 Wycofanie partii `119:9353` 1440x1024 [overlay Dialog 720x423]
- SCR-318 Załadunki `74:9786` 1440x944 — variants: dark=124:13916, tablet=127:19112, E1=132:42621, X1=132:42850, S1=132:43071
- DLG-315 Inna godzina załadunku `119:10864` 1440x944 [overlay Dialog 560x536] — variants: X1=132:43292
- SCR-319 Załadunek — slot `74:10277` 1440x1024 — variants: dark=124:17064, tablet=127:19618, X1=132:43507, X2=132:43720, X3=132:43933, S1=132:44146
- DLG-316 Podpisy przy załadunku `74:10787` 1440x1024 [overlay Dialog 560x570] — variants: S1=132:44359
- SCR-311 Inwentaryzacje `100:5162` 1440x900 — variants: E1=132:36982
- DLG-308 Nowa inwentaryzacja `100:5478` 1440x900 [overlay Dialog 560x440]
- SCR-312 Arkusz spisu `100:5800` 1440x900 — variants: X1=132:37183, S1=132:37413, S2=132:37642
- DLG-309 Zatwierdź inwentaryzację `100:6224` 1440x900 [overlay Dialog 560x395]
- SCR-313 Przesunięcia `100:6614` 1440x900 — variants: E1=132:37871
- DLG-310 Nowe przesunięcie `100:6946` 1440x900 [overlay Dialog 560x554] — variants: X1=132:40932
- SCR-315 Rebalansowanie `100:7338` 1440x900 — variants: E1=132:41146, X1=132:41383
- DLG-311 Akceptuj rebalansowanie `100:7608` 1440x900 [overlay Dialog 560x331]
- DRW-301 Progi rebalansowania `100:7901` 1440x900 [overlay Sheet 480x900]
- DLG-312 Odrzuć propozycję `119:10564` 1440x900 [overlay Dialog 560x426]
- SCR-314 Przesunięcie — szczegóły `100:8240` 1440x900 — variants: S1=132:38077, S2=132:40532, S3=132:40732
- SCR-302 Stany magazynowe `100:8565` 1440x900 — variants: dark=124:13200, tablet=127:14996, E1=132:33611, S1=132:33891
- DLG-302 Punkt zamawiania `100:8993` 1440x900 [overlay Dialog 560x388]
- SCR-301 Magazyny `120:10423` 1440x900 — variants: E1=132:31562, X1=132:31843
- DLG-301 Magazyn `120:10794` 1440x900 [overlay Dialog 720x494] — variants: X1=132:33396
- SCR-303 Partie `119:8433` 1440x900 — variants: dark=124:13281, tablet=127:15594, E1=132:34163
- SCR-305 Śledzenie zamówienia wstecz `119:9898` 1440x900
- SCR-308 Dokument RW / PW / MM `119:10242` 1440x900 — variants: X1=132:36032

### 1:9 04 Logistyka
- SCR-402 Planowanie tras `44:2501` 1440x1040 — variants: dark=124:17197, tablet=127:20739, E1=132:47893
- DLG-401 Parametry przebiegu `73:1144` 1440x1040 [overlay Dialog 560x370]
- SCR-403 Wynik planowania `44:2983` 1440x900 — variants: dark=124:17296, tablet=127:21253, S1=132:48138, S2=132:48360, S3=132:48581, X1=132:48803, S4=132:49025
- DLG-403 Zatwierdź plan `44:3413` 1440x900 [overlay Dialog 560x350]
- DRW-401 Rejs — szczegóły `74:3866` 1440x900 [overlay Sheet 880x900] — variants: X1=132:49247
- DLG-402 Odrzuć plan `106:4138` 1440x900 [overlay Dialog 560x406]
- DLG-405 Kierowca i pojazd `74:4535` 1440x900 [overlay Dialog 560x420] — variants: X1=132:49500
- DLG-404 Naruszenie ograniczeń `74:5228` 1440x900 [overlay AlertDialog 440x220]
- SCR-406 Kurs — szczegóły `73:3669` 1440x960 — variants: dark=124:17427, tablet=127:22153, S1=132:50275, S2=132:50507, S3=132:50738
- SCR-416 Dokumenty przewozowe `73:4168` 1440x900 — variants: E1=132:52213
- SCR-401 Raporty logistyki `73:4515` 1440x984 — variants: dark=124:17129, tablet=127:20158, E1=132:44563, S1=132:44839
- SCR-414 Przesunięcia w puli `102:3866` 1440x900 — variants: X1=132:51835
- SCR-404 Pula przesyłek `106:4580` 1440x900 — variants: E1=132:49780
- SCR-405 Kursy `106:5035` 1440x900 — variants: dark=124:17367, tablet=127:21740, E1=132:50025
- SCR-407 Mapa na żywo `106:5434` 1440x900 — variants: S1=132:50970
- SCR-408 Flota `106:5735` 1440x900 — variants: E1=132:51151
- DLG-406 Pojazd `106:6042` 1440x900 [overlay Dialog 560x392]
- SCR-409 Pojazd — szczegóły `106:6365` 1440x900
- SCR-410 Typy pojazdów `106:6700` 1440x900
- DLG-407 Typ pojazdu `106:7008` 1440x900 [overlay Dialog 560x514]
- SCR-411 Kierowcy `106:7411` 1440x900 — variants: E1=132:51347
- DLG-408 Kierowca `106:7724` 1440x900 [overlay Dialog 560x470]
- SCR-412 Bazy (depoty) `106:8048` 1440x900
- DLG-409 Baza `106:8303` 1440x900 [overlay Dialog 560x414]
- SCR-413 Doki i sloty `106:8607` 1440x900 — variants: X1=132:51542
- SCR-415 Przesyłki zagrożone `106:8999` 1440x900 — variants: E1=132:52031
- DLG-410 Działanie dla przesyłki `106:9258` 1440x900 [overlay Dialog 560x536]
- SCR-418 Ustawienia planowania `106:9739` 1440x900
- SCR-417 Huby przeładunkowe `106:9928` 1440x900 — variants: S1=132:55063

### 1:10 05 Kierowca (mobile)
- SCR-501 Mój kurs dziś `91:31691` 390x844 — variants: dark=124:17520, E1=132:55208, S1=132:55375, X1=132:55497
- DLG-501 Rozpocznij kurs `91:31800` 390x844 [overlay Drawer 390x416]
- SCR-502 Odbiór u sprzedawcy `42:7858` 390x844 — variants: dark=124:17549, X1=132:55619, S1=132:55790
- DLG-503 Plomba `91:32083` 390x844 [overlay Drawer 390x410]
- DLG-502 Odbiór częściowy `108:1572` 390x844 [overlay Drawer 390x611]
- SCR-504 Dostawa do odbiorcy `42:8018` 390x844 — variants: dark=124:17605
- DLG-506 Nie można doręczyć `95:5957` 390x844 [overlay Drawer 390x786]
- DLG-505 Plomba się nie zgadza `107:1433` 390x844 [overlay Drawer 390x616]
- SCR-505 Potwierdzenie doręczenia `42:8156` 390x844 — variants: dark=124:20060, X1=132:56160, S1=132:56238
- DLG-504 Brak lub uszkodzenie `91:32288` 390x844 [overlay Drawer 390x588]
- SCR-503 Skaner HU `91:31980` 390x844 — variants: dark=124:17567, X1=132:55925, X2=132:56006, X3=132:56083
- SCR-506 Mapa trasy `91:32444` 390x844 — variants: dark=124:20071, X1=132:56316
- SCR-507 Zakończ kurs `91:32523` 390x844 — variants: dark=124:20089, X1=132:56406
- SCR-508 Dokumenty kursu `107:1637` 390x844 — variants: dark=124:20119

### 1:11 06 Finanse i ryzyko
- SCR-605 Kolejka weryfikacji ryzyka `95:3461` 1440x900 — variants: dark=124:20219, tablet=127:23153, E1=132:57167
- SCR-606 Weryfikacja zamówienia `95:3865` 1440x900 — variants: dark=124:20272, tablet=127:23542, S1=132:57360, S2=132:57590
- DLG-603 Zatwierdź zamówienie `95:4218` 1440x900 [overlay Dialog 560x422]
- DLG-604 Odrzuć zamówienie `95:4575` 1440x900 [overlay Dialog 560x438]
- SCR-601 Finanse platformy `109:1107` 1440x900 — variants: dark=124:20165, tablet=127:22676, E1=132:56478
- SCR-602 Naliczenia prowizji `109:1461` 1440x900 — variants: E1=132:56726
- SCR-603 Stawki prowizji `109:1907` 1440x900
- DLG-601 Stawka prowizji `109:2243` 1440x900 [overlay Dialog 560x488]
- SCR-604 Płatności przelewem `109:2617` 1440x900 — variants: E1=132:56979
- SCR-607 Oceny ryzyka firm `109:2946` 1440x900
- SCR-608 Zwroty ręczne `109:3368` 1440x900 — variants: E1=132:57820

### 1:12 07 Platforma (Admin)
- SCR-711 Weryfikacja firm (KYB) `43:1244` 1440x900 — variants: dark=124:20506, tablet=127:24790, E1=132:59710
- SCR-712 Wniosek KYB `43:1782` 1440x1008 — variants: dark=124:22503, tablet=127:25309, X1=132:59968, X2=132:60165, S1=132:60362
- DLG-712 Zatwierdź firmę `43:2196` 1440x1008 [overlay Dialog 560x446] — variants: X1=132:60559
- DLG-711 Poproś o uzupełnienie `64:4938` 1440x1008 [overlay Dialog 560x482]
- DLG-713 Odrzuć wniosek `111:6003` 1440x1008 [overlay Dialog 560x422]
- SCR-701 Moderacja katalogu `60:1244` 1440x900 — variants: dark=124:20361, tablet=127:23931, E1=132:58578
- SCR-702 Zgłoszenie — przegląd `60:1774` 1440x900 — variants: dark=124:20420, tablet=127:24424, S1=132:58820
- DLG-701 Zatwierdź produkt `60:2141` 1440x900 [overlay Dialog 560x480]
- DLG-702 Połącz z produktem `60:2494` 1440x900 [overlay Dialog 560x426] — variants: X1=132:59047
- DLG-703 Odrzuć zgłoszenie `110:6978` 1440x900 [overlay Dialog 560x406]
- SCR-724 Spór — rozstrzygnięcie `95:2766` 1440x900 — variants: S1=132:61642, S2=132:61876, S3=132:62110
- DLG-721 Rozstrzygnięcie sporu `95:3061` 1440x900 [overlay Dialog 560x610] — variants: X1=132:62343
- SCR-723 Spory `95:7086` 1440x900 — variants: E1=132:61401
- SCR-700 Pulpit platformy `103:13282` 1440x936 — variants: S1=132:58387
- SCR-726 Analityka platformy `103:13642` 1440x1000 — variants: dark=124:22568, tablet=127:25801, S1=132:62822
- SCR-731 Role platformy `103:14078` 1440x900
- DLG-732 Role pracownika `103:14371` 1440x900 [overlay Dialog 560x442] — variants: X1=132:63203
- DLG-731 Zaproś pracownika platformy `111:7927` 1440x900 [overlay Dialog 560x542] — variants: X1=132:63016
- SCR-703 Duplikaty `110:7317` 1440x900 — variants: E1=132:59265
- SCR-704 Scalanie produktów `110:7657` 1440x900
- DLG-704 Potwierdź scalenie `110:7967` 1440x900 [overlay Dialog 560x382] — variants: X1=132:59497
- SCR-705 Atrybuty kategorii `110:8295` 1440x900
- DLG-705 Atrybut `110:8644` 1440x900 [overlay Dialog 560x516]
- SCR-706 Produkty katalogu `110:9020` 1440x900
- SCR-707 Produkt — edycja `110:9375` 1440x900
- SCR-721 Firmy `111:6876` 1440x900 — variants: E1=132:60753
- SCR-722 Firma — szczegóły `111:7264` 1440x900 — variants: S1=132:60999, S2=132:61200
- DLG-714 Zablokuj firmę `112:7714` 1440x900 [overlay Dialog 560x458]
- SCR-725 Dziennik audytu `111:7618` 1440x900 — variants: E1=132:62582
- SCR-732 Ustawienia platformy `111:8268` 1440x900

### 1:13 08 Firma (Company)
- SCR-801 Pierwsze kroki `63:28` 1440x968 — variants: dark=124:22631, tablet=127:26262, S1=132:63380, S2=132:63656
- SCR-802 Profil firmy `63:438` 1440x900 — variants: dark=124:22705, tablet=127:26714, X1=132:63874, X2=132:64095
- DLG-801 Zmień rachunek bankowy `63:720` 1440x900 [overlay Dialog 560x440] — variants: X1=132:66833
- SCR-803 Weryfikacja firmy `64:1616` 1440x900 — variants: dark=124:22791, tablet=127:27055, S1=132:67052, S2=132:67245, S3=132:67438, S4=132:67630, S5=132:67823, S6=132:68016
- DLG-802 Dodaj dokument `64:1999` 1440x900 [overlay Dialog 560x344] — variants: X1=132:68209, X2=132:68407
- DLG-803 Wyślij do weryfikacji `64:2400` 1440x900 [overlay Dialog 560x362]
- SCR-806 Integracje `97:1616` 1440x900 — variants: E1=132:69734
- DLG-808 Nowe połączenie `97:2013` 1440x900 [overlay Dialog 560x484]
- DLG-809 Klucz API `97:2415` 1440x900 [overlay Dialog 560x384]
- DLG-810 Import pliku `98:4900` 1440x900 [overlay Dialog 560x466] — variants: X1=132:69972
- SCR-808 Mapowanie pól `97:3510` 1440x900
- SCR-809 Raport importu `97:3806` 1440x1056 — variants: dark=124:22948, tablet=127:28206, L1=132:70208, S1=132:70492, X1=132:70738, X2=132:70984
- DLG-811 Błąd wiersza `97:4255` 1440x1056 [overlay Dialog 560x430]
- SCR-810 Webhooki `97:4686` 1440x900 — variants: E1=132:71230
- DLG-812 Webhook `97:5025` 1440x900 [overlay Dialog 560x546] — variants: X1=132:71420
- DLG-813 Test webhooka `97:5384` 1440x900 [overlay Dialog 560x418] — variants: S1=132:71607, X1=132:71782
- DLG-814 Sekret HMAC `113:6248` 1440x900 [overlay Dialog 560x508]
- SCR-811 Log dostaw webhooków `97:5725` 1440x900 — variants: E1=132:71958
- SCR-812 Eksporty `97:6155` 1440x900 — variants: E1=132:72207
- SCR-807 Połączenie — szczegóły `97:6469` 1440x900
- SCR-804 Pracownicy `103:19412` 1440x900 — variants: dark=124:22849, tablet=127:27483, E1=132:68598
- DLG-804 Zaproś pracownika `103:19706` 1440x900 [overlay Dialog 560x566] — variants: X1=132:68788
- DLG-805 Role pracownika `103:20034` 1440x900 [overlay Dialog 560x370] — variants: X1=132:68977
- DLG-806 Dezaktywuj pracownika `114:6604` 1440x900 [overlay Dialog 560x318] — variants: X1=132:69154
- SCR-805 Lokalizacje `113:5851` 1440x900 — variants: dark=124:22896, tablet=127:27812, E1=132:69324
- DLG-807 Adres dostawy `113:6597` 1440x900 [overlay Dialog 720x514] — variants: X1=132:69528
## Screen pages — full frame listing
Format: node id | frame name | size | variant | shell (sidebar-shell / auth-card / mobile) | overlay info

## Page 1:5 00 Auth & Shell

### SCR-001 Strona startowa  (section 62:244)
  - [text] 62:245 'caption · SCR-001'
  - 62:28 | SCR-001 Strona startowa | 1440x969 | base | -
### SCR-005 Rejestracja firmy  (section 62:402)
  - [text] 62:403 'caption · SCR-005'
  - 62:246 | SCR-005 Rejestracja firmy | 1440x1000 | base | auth-card
  - 124:28 | SCR-005 · Dark | 1440x1000 | dark | auth-card
  - 131:277 | SCR-005 · Stan X1 | 1440x1000 | state X1 | auth-card
  - 131:393 | SCR-005 · Stan X2 | 1440x1000 | state X2 | auth-card
### SCR-006 Rejestracja przyjęta  (section 62:531)
  - [text] 62:532 'caption · SCR-006'
  - 62:404 | SCR-006 Rejestracja przyjęta | 1440x900 | base | auth-card
### SCR-002 Przekierowanie do logowania  (section 62:594)
  - [text] 62:595 'caption · SCR-002'
  - 62:533 | SCR-002 Przekierowanie do logowania | 1440x900 | base | auth-card
  - 123:28 | SCR-002 · Dark | 1440x900 | dark | auth-card
  - 131:28 | SCR-002 · Stan X1 | 1440x900 | state X1 | auth-card
### SCR-108 Zamówienie — szczegóły  (section 95:7084)
  - [text] 95:7085 'caption · SCR-108'
  - 95:6462 | DLG-010 Podgląd dokumentu PDF | 1440x1048 | base | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Dialog 720x716
  - 131:2145 | DLG-010 · Stan L1 | 1440x1048 | state L1 | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Dialog 720x378
  - 131:2447 | DLG-010 · Stan X1 | 1440x1048 | state X1 | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Dialog 720x800
### SCR-008 Ustaw hasło (zaproszenie)  (section 103:21010)
  - [text] 103:21011 'caption · SCR-008'
  - 103:20920 | SCR-008 Ustaw hasło (zaproszenie) | 1440x900 | base | auth-card
  - 131:492 | SCR-008 · Stan X1 | 1440x900 | state X1 | auth-card
### SCR-004 Kończenie logowania  (section 103:21105)
  - [text] 103:21106 'caption · SCR-004'
  - 103:21012 | SCR-004 Kończenie logowania | 1440x900 | base | auth-card
  - 123:70 | SCR-004 · Dark | 1440x900 | dark | auth-card
  - 131:209 | SCR-004 · Stan X1 | 1440x900 | state X1 | auth-card
### SCR-007 Wybór przestrzeni roboczej  (section 103:21195)
  - [text] 103:21196 'caption · SCR-007'
  - 103:21107 | SCR-007 Wybór przestrzeni roboczej | 1440x900 | base | auth-card
  - 124:75 | SCR-007 · Dark | 1440x900 | dark | auth-card
### SCR-009 Szkielet aplikacji  (section 103:21408)
  - [text] 103:21409 'caption · SCR-009'
  - 103:21197 | SCR-009 Szkielet aplikacji | 1440x900 | base | sidebar-shell
  - 103:21410 | DRW-001 Panel powiadomień | 1440x900 | base | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Sheet 420x900
  - 115:2665 | DLG-001 Sesja wkrótce wygaśnie | 1440x900 | base | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Dialog 400x272
  - 124:92 | SCR-009 · Dark | 1440x900 | dark | sidebar-shell
  - 131:557 | SCR-009 · Stan S1 | 1440x900 | state S1 | sidebar-shell
  - 131:867 | SCR-009 · Stan S2 | 1440x900 | state S2 | sidebar-shell
  - 131:1055 | SCR-009 · Stan S3 | 1440x900 | state S3 | sidebar-shell
  - 131:1243 | SCR-009 · Stan S4 | 1440x900 | state S4 | sidebar-shell
  - 131:1902 | DRW-001 · Stan E1 | 1440x900 | state E1 | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Sheet 420x900
### SCR-010 Brak uprawnień  (section 103:21886)
  - [text] 103:21887 'caption · SCR-010'
  - 103:21692 | SCR-010 Brak uprawnień | 1440x900 | base | sidebar-shell
  - 124:116 | SCR-010 · Dark | 1440x900 | dark | sidebar-shell
### SCR-014 Centrum powiadomień  (section 103:22144)
  - [text] 103:22145 'caption · SCR-014'
  - 103:21888 | SCR-014 Centrum powiadomień | 1440x900 | base | sidebar-shell
  - 131:1439 | SCR-014 · Stan E1 | 1440x900 | state E1 | sidebar-shell
### SCR-015 Ustawienia powiadomień  (section 103:22397)
  - [text] 103:22398 'caption · SCR-015'
  - 103:22146 | SCR-015 Ustawienia powiadomień | 1440x900 | base | sidebar-shell
### SCR-003 Logowanie (motyw Keycloak)  (section 115:2011)
  - [text] 115:2012 'caption · SCR-003'
  - 115:1904 | SCR-003 Logowanie (motyw Keycloak) | 1440x900 | base | auth-card
  - 123:41 | SCR-003 · Dark | 1440x900 | dark | auth-card
  - 131:81 | SCR-003 · Stan X1 | 1440x900 | state X1 | auth-card
  - 131:142 | SCR-003 · Stan S1 | 1440x900 | state S1 | auth-card
### SCR-011 Nie znaleziono  (section 115:2182)
  - [text] 115:2183 'caption · SCR-011'
  - 116:3225 | SCR-011 Nie znaleziono | 1440x900 | base | sidebar-shell
### SCR-012 Usługa niedostępna  (section 115:2402)
  - [text] 115:2403 'caption · SCR-012'
  - 116:3379 | SCR-012 Usługa niedostępna | 1440x900 | base | sidebar-shell
### SCR-016 Mój profil  (section 115:2663)
  - [text] 115:2664 'caption · SCR-016'
  - 115:2404 | SCR-016 Mój profil | 1440x900 | base | sidebar-shell
  - 117:3208 | DLG-002 Eksport danych osobowych | 1440x900 | base | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Dialog 560x466
### SCR-215 Umowy cenowe  (section 115:3265)
  - [text] 115:3266 'caption · SCR-215'
  - 115:2902 | DLG-011 Potwierdzenie operacji | 1440x900 | base | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Dialog 400x354
### SCR-114 Nowe zapytanie — parametry  (section 115:3714)
  - [text] 115:3715 'caption · SCR-114'
  - 116:3556 | DLG-012 Niezapisane zmiany | 1440x1080 | base | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Dialog 560x194
### Toasts · prototyp  (section 134:5928)
  - 134:5929 | TOAST · Skopiowano identyfikator | 356x50 | base | -
  - 134:5939 | TOAST · Oznaczono jako przeczytane | 356x50 | base | -
  - 134:5949 | TOAST · Zapisano ustawienia | 356x50 | base | -
  - 134:5959 | TOAST · Eksport w przygotowaniu — wyślemy e-mail | 356x50 | base | -
  - 134:5969 | TOAST · Pobieranie: Pobierz PDF | 356x50 | base | -
  - 134:5980 | TOAST · Otwieranie podglądu wydruku… | 356x50 | base | -

_Counts: {'sections': 19, 'frames': 49, 'base': 15, 'dark': 7, 'state': 15, 'overlay': 9, 'toast': 6}; distinct IDs: 21_

## Page 1:6 01 Zakupy (Buyer)

### SCR-102 Katalog produktów  (section 36:4425)
  - [text] 36:4426 'caption · SCR-102'
  - 36:3915 | SCR-102 Katalog produktów | 1440x900 | base | sidebar-shell
  - 36:5160 | DLG-101 Dodaj do koszyka | 1440x900 | base | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Dialog 560x543
  - 124:125 | SCR-102 · Dark | 1440x900 | dark | sidebar-shell
  - 126:28 | SCR-102 · Tablet | 1024x900 | tablet | sidebar-shell
  - 131:3219 | SCR-102 · Stan E1 | 1440x900 | state E1 | sidebar-shell
  - 131:4320 | DLG-101 · Stan X1 | 1440x900 | state X1 | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Dialog 560x627
### SCR-105 Zamówienie (checkout)  (section 36:5158)
  - [text] 36:5159 'caption · SCR-105'
  - 61:11693 | SCR-105 Zamówienie (checkout) | 1440x1064 | base | sidebar-shell
  - 61:12069 | DLG-102 Koszt dostawy — szczegóły | 1440x1064 | base | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Dialog 560x536
  - 61:13449 | DLG-103 Cena dostawy się zmieniła | 1440x1064 | base | sidebar-shell | OVERLAY CLONE: base screen + Scrim + AlertDialog 440x220
  - 124:434 | SCR-105 · Dark | 1440x1064 | dark | sidebar-shell
  - 127:28 | SCR-105 · Tablet | 1024x1064 | tablet | sidebar-shell
  - 131:5152 | SCR-105 · Stan L1 | 1440x1064 | state L1 | sidebar-shell
  - 131:5429 | SCR-105 · Stan X1 | 1440x1064 | state X1 | sidebar-shell
  - 131:5692 | SCR-105 · Stan X2 | 1440x1064 | state X2 | sidebar-shell
  - 131:5947 | SCR-105 · Stan X3 | 1440x1064 | state X3 | sidebar-shell
  - 131:7768 | SCR-105 · Stan X4 | 1440x1064 | state X4 | sidebar-shell
  - 131:8023 | SCR-105 · Stan S1 | 1440x1064 | state S1 | sidebar-shell
  - 131:8278 | DLG-102 · Stan S1 | 1440x1064 | state S1 | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Dialog 560x640
### SCR-104 Koszyk  (section 36:5789)
  - [text] 36:5790 'caption · SCR-104'
  - 36:5408 | SCR-104 Koszyk | 1440x900 | base | sidebar-shell
  - 124:347 | SCR-104 · Dark | 1440x900 | dark | sidebar-shell
  - 126:1242 | SCR-104 · Tablet | 1024x900 | tablet | sidebar-shell
  - 131:4640 | SCR-104 · Stan E1 | 1440x900 | state E1 | sidebar-shell
  - 131:4904 | SCR-104 · Stan S1 | 1440x900 | state S1 | sidebar-shell
### SCR-106 Zamówienia złożone  (section 37:2247)
  - [text] 37:2248 'caption · SCR-106'
  - 37:1883 | SCR-106 Zamówienia złożone | 1440x900 | base | sidebar-shell
  - 37:2249 | DLG-108 Opłać zamówienie | 1440x900 | base | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Dialog 560x559
  - 124:536 | SCR-106 · Dark | 1440x900 | dark | sidebar-shell
  - 127:703 | SCR-106 · Tablet | 1024x900 | tablet | sidebar-shell
  - 131:8542 | SCR-106 · Stan S1 | 1440x900 | state S1 | sidebar-shell
  - 131:8785 | SCR-106 · Stan S2 | 1440x900 | state S2 | sidebar-shell
  - 132:965 | DLG-108 · Stan X1 | 1440x900 | state X1 | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Dialog 560x643
  - 132:1214 | DLG-108 · Stan X2 | 1440x900 | state X2 | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Dialog 560x643
### SCR-111 Stripe Checkout (test)  (section 37:2564)
  - [text] 37:2565 'caption · SCR-111'
  - 37:2468 | SCR-111 Stripe Checkout (test) | 1440x900 | base | auth-card
  - 124:3278 | SCR-111 · Dark | 1440x900 | dark | auth-card
  - 127:3208 | SCR-111 · Tablet | 1024x900 | tablet | auth-card
### SCR-112 Wynik płatności  (section 37:2778)
  - [text] 37:2779 'caption · SCR-112'
  - 37:2566 | SCR-112 Wynik płatności | 1440x900 | base | sidebar-shell
  - 124:3317 | SCR-112 · Dark | 1440x900 | dark | sidebar-shell
  - 127:3286 | SCR-112 · Tablet | 1024x900 | tablet | sidebar-shell
  - 132:1455 | SCR-112 · Stan L1 | 1440x900 | state L1 | sidebar-shell
  - 132:1655 | SCR-112 · Stan S1 | 1440x900 | state S1 | sidebar-shell
  - 132:1839 | SCR-112 · Stan X1 | 1440x900 | state X1 | sidebar-shell
  - 132:2025 | SCR-112 · Stan S2 | 1440x900 | state S2 | sidebar-shell
### SCR-108 Zamówienie — szczegóły  (section 37:3234)
  - [text] 37:3235 'caption · SCR-108'
  - 39:3719 | SCR-108 Zamówienie — szczegóły | 1440x1048 | base | sidebar-shell
  - 39:4154 | DLG-105 Potwierdź odbiór | 1440x1048 | base | sidebar-shell | OVERLAY CLONE: base screen + Scrim + AlertDialog 440x200
  - 92:8983 | DLG-107 Potwierdzenie doręczenia (PoD) | 1440x1048 | base | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Dialog 720x634
  - 92:9474 | DLG-106 Zgłoś spór | 1440x1048 | base | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Dialog 720x548
  - 121:68020 | DLG-104 Anuluj zamówienie | 1440x1048 | base | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Dialog 560x432
  - 121:70363 | DRW-101 Śledzenie przesyłki | 1440x1048 | base | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Sheet 440x1048
  - 124:2970 | SCR-108 · Dark | 1440x1048 | dark | sidebar-shell
  - 127:1672 | SCR-108 · Tablet | 1024x1048 | tablet | sidebar-shell
  - 131:9345 | SCR-108 · Stan S1 | 1440x1048 | state S1 | sidebar-shell
  - 131:9618 | SCR-108 · Stan S2 | 1440x1048 | state S2 | sidebar-shell
  - 131:9891 | SCR-108 · Stan S3 | 1440x1048 | state S3 | sidebar-shell
  - 131:10164 | SCR-108 · Stan S4 | 1440x1048 | state S4 | sidebar-shell
  - 131:10437 | SCR-108 · Stan S5 | 1440x1048 | state S5 | sidebar-shell
  - 131:10710 | DLG-104 · Stan X1 | 1440x1048 | state X1 | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Dialog 560x412
  - 131:10972 | DLG-106 · Stan X1 | 1440x1048 | state X1 | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Dialog 720x632
  - 131:11257 | DLG-106 · Stan X2 | 1440x1048 | state X2 | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Dialog 720x632
  - 131:11535 | DRW-101 · Stan S1 | 1440x1048 | state S1 | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Sheet 440x1048
  - 131:11856 | DRW-101 · Stan S2 | 1440x1048 | state S2 | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Sheet 440x1048
### SCR-113 Zapytania ofertowe  (section 46:3519)
  - [text] 46:3520 'caption · SCR-113'
  - 46:2940 | SCR-113 Zapytania ofertowe | 1440x900 | base | sidebar-shell
  - 124:3342 | SCR-113 · Dark | 1440x900 | dark | sidebar-shell
  - 127:3584 | SCR-113 · Tablet | 1024x900 | tablet | sidebar-shell
  - 132:2203 | SCR-113 · Stan E1 | 1440x900 | state E1 | sidebar-shell
### SCR-115 Nowe zapytanie — pozycje  (section 46:4337)
  - [text] 46:4338 'caption · SCR-115'
  - 48:4331 | SCR-115 Nowe zapytanie — pozycje | 1440x900 | base | sidebar-shell
  - 49:5188 | DLG-110 Dodaj z katalogu | 1440x900 | base | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Dialog 560x655
  - 49:5666 | DLG-111 Pozycja opisowa | 1440x900 | base | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Dialog 560x552
  - 121:68465 | DLG-112 Import pozycji z CSV | 1440x900 | base | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Dialog 720x534
  - 124:3524 | SCR-115 · Dark | 1440x900 | dark | sidebar-shell
  - 127:4636 | SCR-115 · Tablet | 1024x900 | tablet | sidebar-shell
  - 132:2848 | SCR-115 · Stan E1 | 1440x900 | state E1 | sidebar-shell
  - 132:3122 | SCR-115 · Stan X1 | 1440x900 | state X1 | sidebar-shell
  - 132:3380 | DLG-110 · Stan E1 | 1440x900 | state E1 | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Dialog 560x422
  - 132:3652 | DLG-111 · Stan X1 | 1440x900 | state X1 | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Dialog 560x636
  - 132:3878 | DLG-112 · Stan X1 | 1440x900 | state X1 | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Dialog 720x618
### SCR-117 Nowe zapytanie — podsumowanie  (section 46:4998)
  - [text] 46:4999 'caption · SCR-117'
  - 49:6125 | SCR-117 Nowe zapytanie — podsumowanie | 1440x900 | base | sidebar-shell
  - 124:3664 | SCR-117 · Dark | 1440x900 | dark | sidebar-shell
  - 127:5647 | SCR-117 · Tablet | 1024x900 | tablet | sidebar-shell
  - 132:4383 | SCR-117 · Stan X1 | 1440x900 | state X1 | sidebar-shell
### SCR-114 Nowe zapytanie — parametry  (section 48:4329)
  - [text] 48:4330 'caption · SCR-114'
  - 61:12473 | SCR-114 Nowe zapytanie — parametry | 1440x1080 | base | sidebar-shell
  - 124:3416 | SCR-114 · Dark | 1440x1080 | dark | sidebar-shell
  - 127:4132 | SCR-114 · Tablet | 1024x1080 | tablet | sidebar-shell
  - 132:2538 | SCR-114 · Stan X1 | 1440x1080 | state X1 | sidebar-shell
### SCR-116 Nowe zapytanie — sprzedawcy  (section 48:5820)
  - [text] 48:5821 'caption · SCR-116'
  - 61:12890 | SCR-116 Nowe zapytanie — sprzedawcy | 1440x984 | base | sidebar-shell
  - 124:3592 | SCR-116 · Dark | 1440x984 | dark | sidebar-shell
  - 127:5101 | SCR-116 · Tablet | 1024x984 | tablet | sidebar-shell
  - 132:4129 | SCR-116 · Stan S1 | 1440x984 | state S1 | sidebar-shell
### SCR-118 Zapytanie — przebieg  (section 50:5999)
  - [text] 50:6000 'caption · SCR-118'
  - 50:5483 | SCR-118 Zapytanie — przebieg | 1440x1040 | base | sidebar-shell
  - 121:69011 | DLG-113 Anuluj zapytanie | 1440x1040 | base | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Dialog 560x458
  - 121:69507 | DLG-114 Pytanie sprzedawcy | 1440x1040 | base | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Dialog 560x410
  - 124:6448 | SCR-118 · Dark | 1440x1040 | dark | sidebar-shell
  - 127:6077 | SCR-118 · Tablet | 1024x1040 | tablet | sidebar-shell
  - 132:4662 | SCR-118 · Stan S1 | 1440x1040 | state S1 | sidebar-shell
  - 132:4921 | SCR-118 · Stan S2 | 1440x1040 | state S2 | sidebar-shell
  - 132:7608 | SCR-118 · Stan S3 | 1440x1040 | state S3 | sidebar-shell
  - 132:7868 | SCR-118 · Stan S4 | 1440x1040 | state S4 | sidebar-shell
  - 132:8127 | SCR-118 · Stan S5 | 1440x1040 | state S5 | sidebar-shell
### SCR-119 Porównanie ofert  (section 50:6505)
  - [text] 50:6506 'caption · SCR-119'
  - 52:7587 | SCR-119 Porównanie ofert | 1440x1056 | base | sidebar-shell
  - 52:8100 | DRW-103 Oferta sprzedawcy — szczegóły | 1440x1056 | base | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Sheet 560x1056
  - 52:8653 | DLG-115 Kontrpropozycja | 1440x1056 | base | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Dialog 560x566
  - 121:70868 | DRW-102 Wagi oceny | 1440x1056 | base | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Sheet 420x1056
  - 124:6555 | SCR-119 · Dark | 1440x1056 | dark | sidebar-shell
  - 127:6614 | SCR-119 · Tablet | 1024x1056 | tablet | sidebar-shell
  - 132:8387 | SCR-119 · Stan E1 | 1440x1056 | state E1 | sidebar-shell
  - 132:8689 | SCR-119 · Stan S1 | 1440x1056 | state S1 | sidebar-shell
  - 132:8983 | SCR-119 · Stan S2 | 1440x1056 | state S2 | sidebar-shell
  - 132:9277 | DRW-102 · Stan X1 | 1440x1056 | state X1 | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Sheet 420x1056
  - 132:9571 | DLG-115 · Stan X1 | 1440x1056 | state X1 | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Dialog 560x566
### SCR-120 Przydział zapytania  (section 50:7945)
  - [text] 50:7946 'caption · SCR-120'
  - 54:7564 | SCR-120 Przydział zapytania | 1440x900 | base | sidebar-shell
  - 54:7888 | DLG-117 Potwierdź przydział | 1440x900 | base | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Dialog 560x450
  - 121:69983 | DLG-116 Nowa wycena dostawy | 1440x900 | base | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Dialog 560x407
  - 124:6687 | SCR-120 · Dark | 1440x900 | dark | sidebar-shell
  - 127:7163 | SCR-120 · Tablet | 1024x900 | tablet | sidebar-shell
  - 132:9864 | SCR-120 · Stan X1 | 1440x900 | state X1 | sidebar-shell
  - 132:10084 | SCR-120 · Stan X2 | 1440x900 | state X2 | sidebar-shell
  - 132:10304 | SCR-120 · Stan X3 | 1440x900 | state X3 | sidebar-shell
  - 132:10524 | SCR-120 · Stan X4 | 1440x900 | state X4 | sidebar-shell
### SCR-121 Przydział zakończony  (section 50:8679)
  - [text] 50:8680 'caption · SCR-121'
  - 50:8328 | SCR-121 Przydział zakończony | 1440x900 | base | sidebar-shell
  - 124:6754 | SCR-121 · Dark | 1440x900 | dark | sidebar-shell
  - 127:7573 | SCR-121 · Tablet | 1024x900 | tablet | sidebar-shell
  - 132:10744 | SCR-121 · Stan S1 | 1440x900 | state S1 | sidebar-shell
  - 132:10948 | SCR-121 · Stan S2 | 1440x900 | state S2 | sidebar-shell
### SCR-109 Faktury  (section 92:8155)
  - [text] 92:8156 'caption · SCR-109'
  - 93:9302 | SCR-109 Faktury | 1440x900 | base | sidebar-shell
  - 124:3078 | SCR-109 · Dark | 1440x900 | dark | sidebar-shell
  - 127:2191 | SCR-109 · Tablet | 1024x900 | tablet | sidebar-shell
  - 131:12161 | SCR-109 · Stan E1 | 1440x900 | state E1 | sidebar-shell
### SCR-110 Faktura — szczegóły  (section 92:8573)
  - [text] 92:8574 'caption · SCR-110'
  - 92:8157 | SCR-110 Faktura — szczegóły | 1440x900 | base | sidebar-shell
  - 92:8575 | DLG-109 Dane do przelewu | 1440x900 | base | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Dialog 560x438
  - 124:3162 | SCR-110 · Dark | 1440x900 | dark | sidebar-shell
  - 127:2765 | SCR-110 · Tablet | 1024x900 | tablet | sidebar-shell
  - 131:12449 | SCR-110 · Stan S1 | 1440x900 | state S1 | sidebar-shell
  - 132:28 | SCR-110 · Stan S2 | 1440x900 | state S2 | sidebar-shell
  - 132:419 | SCR-110 · Stan S3 | 1440x900 | state S3 | sidebar-shell
  - 132:696 | SCR-110 · Stan S4 | 1440x900 | state S4 | sidebar-shell
### SCR-123 Spór — szczegóły  (section 92:10306)
  - [text] 92:10307 'caption · SCR-123'
  - 93:9855 | SCR-123 Spór — szczegóły | 1440x960 | base | sidebar-shell
  - 132:11356 | SCR-123 · Stan S1 | 1440x960 | state S1 | sidebar-shell
  - 132:11606 | SCR-123 · Stan S2 | 1440x960 | state S2 | sidebar-shell
  - 132:11856 | SCR-123 · Stan S3 | 1440x960 | state S3 | sidebar-shell
  - 132:12105 | SCR-123 · Stan S4 | 1440x960 | state S4 | sidebar-shell
  - 132:12354 | SCR-123 · Stan S5 | 1440x960 | state S5 | sidebar-shell
### SCR-101 Pulpit zakupów  (section 103:9778)
  - [text] 103:9779 'caption · SCR-101'
  - 103:9288 | SCR-101 Pulpit zakupów | 1440x936 | base | sidebar-shell
  - 131:2733 | SCR-101 · Stan E1 | 1440x936 | state E1 | sidebar-shell
  - 131:2980 | SCR-101 · Stan S1 | 1440x936 | state S1 | sidebar-shell
### SCR-103 Karta produktu  (section 103:10182)
  - [text] 103:10183 'caption · SCR-103'
  - 105:9936 | SCR-103 Karta produktu | 1440x900 | base | sidebar-shell
  - 124:274 | SCR-103 · Dark | 1440x900 | dark | sidebar-shell
  - 126:821 | SCR-103 · Tablet | 1024x900 | tablet | sidebar-shell
  - 131:3634 | SCR-103 · Stan E1 | 1440x900 | state E1 | sidebar-shell
  - 131:3868 | SCR-103 · Stan S1 | 1440x900 | state S1 | sidebar-shell
  - 131:4094 | SCR-103 · Stan S2 | 1440x900 | state S2 | sidebar-shell
### SCR-107 Zamówienia  (section 121:67042)
  - [text] 121:67043 'caption · SCR-107'
  - 121:66591 | SCR-107 Zamówienia | 1440x900 | base | sidebar-shell
  - 124:618 | SCR-107 · Dark | 1440x900 | dark | sidebar-shell
  - 127:1139 | SCR-107 · Tablet | 1024x900 | tablet | sidebar-shell
  - 131:9028 | SCR-107 · Stan E1 | 1440x900 | state E1 | sidebar-shell
### SCR-122 Spory  (section 121:67322)
  - [text] 121:67323 'caption · SCR-122'
  - 121:67044 | SCR-122 Spory | 1440x900 | base | sidebar-shell
  - 132:11152 | SCR-122 · Stan E1 | 1440x900 | state E1 | sidebar-shell
### SCR-124 Umowy cenowe  (section 121:67623)
  - [text] 121:67624 'caption · SCR-124'
  - 121:67324 | SCR-124 Umowy cenowe | 1440x900 | base | sidebar-shell
  - 132:14965 | SCR-124 · Stan E1 | 1440x900 | state E1 | sidebar-shell
### SCR-125 Finanse (zakupy)  (section 121:68018)
  - [text] 121:68019 'caption · SCR-125'
  - 121:67625 | SCR-125 Finanse (zakupy) | 1440x900 | base | sidebar-shell
  - 132:15172 | SCR-125 · Stan S1 | 1440x900 | state S1 | sidebar-shell
### Toasts · prototyp  (section 134:47345)
  - 134:47346 | TOAST · Dodano do koszyka | 356x50 | base | -
  - 134:47356 | TOAST · Usunięto z koszyka | 356x50 | base | -
  - 134:47366 | TOAST · Pobieranie: Eksport CSV | 356x50 | base | -
  - 134:47377 | TOAST · Zamówienie anulowane | 356x50 | base | -
  - 134:47387 | TOAST · Zamówienie zakończone | 356x50 | base | -
  - 134:47397 | TOAST · Pobieranie: Pobierz PoD (PDF) | 356x50 | base | -
  - 134:47408 | TOAST · Skopiowano | 356x50 | base | -
  - 134:47418 | TOAST · Zapisano szkic | 356x50 | base | -
  - 134:47428 | TOAST · Usunięto pozycję | 356x50 | base | -
  - 134:47438 | TOAST · Dodano pozycję | 356x50 | base | -
  - 134:47448 | TOAST · Pobieranie: Pobierz szablon | 356x50 | base | -
  - 134:47459 | TOAST · Zaimportowano 12 pozycji | 356x50 | base | -
  - 134:47469 | TOAST · Zapytanie anulowane | 356x50 | base | -
  - 134:47479 | TOAST · Odpowiedź opublikowana | 356x50 | base | -
  - 134:47489 | TOAST · Wysłano kontrpropozycję | 356x50 | base | -
  - 134:47499 | TOAST · Dodano komentarz | 356x50 | base | -

_Counts: {'sections': 26, 'frames': 174, 'base': 25, 'dark': 20, 'state': 73, 'overlay': 34, 'tablet': 20, 'toast': 16}; distinct IDs: 45_

## Page 1:7 02 Sprzedaż (Seller)

### SCR-217 Zapytania dla mnie  (section 55:698)
  - [text] 55:699 'caption · SCR-217'
  - 56:1714 | SCR-217 Zapytania dla mnie | 1440x900 | base | sidebar-shell
  - 124:10273 | SCR-217 · Dark | 1440x900 | dark | sidebar-shell
  - 127:12123 | SCR-217 · Tablet | 1024x900 | tablet | sidebar-shell
  - 132:25535 | SCR-217 · Stan E1 | 1440x900 | state E1 | sidebar-shell
### SCR-218 Zapytanie — szczegóły  (section 55:1036)
  - [text] 55:1037 'caption · SCR-218'
  - 56:2211 | SCR-218 Zapytanie — szczegóły | 1440x900 | base | sidebar-shell
  - 118:11175 | DLG-211 Pytanie do kupującego | 1440x900 | base | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Dialog 560x422
  - 124:10337 | SCR-218 · Dark | 1440x900 | dark | sidebar-shell
  - 127:12616 | SCR-218 · Tablet | 1024x900 | tablet | sidebar-shell
  - 132:25784 | SCR-218 · Stan S1 | 1440x900 | state S1 | sidebar-shell
### SCR-219 Formularz oferty  (section 55:1414)
  - [text] 55:1415 'caption · SCR-219'
  - 55:1038 | SCR-219 Formularz oferty | 1440x1000 | base | sidebar-shell
  - 55:1416 | DLG-212 Zamiennik | 1440x1000 | base | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Dialog 720x593
  - 124:10431 | SCR-219 · Dark | 1440x1000 | dark | sidebar-shell
  - 127:12992 | SCR-219 · Tablet | 1024x1000 | tablet | sidebar-shell
  - 132:27596 | SCR-219 · Stan X1 | 1440x1000 | state X1 | sidebar-shell
  - 132:27832 | SCR-219 · Stan X2 | 1440x1000 | state X2 | sidebar-shell
  - 132:28068 | SCR-219 · Stan X3 | 1440x1000 | state X3 | sidebar-shell
### SCR-220 Moje oferty w zapytaniach  (section 55:2247)
  - [text] 55:2248 'caption · SCR-220'
  - 55:1854 | SCR-220 Moje oferty w zapytaniach | 1440x900 | base | sidebar-shell
  - 118:11519 | DLG-213 Wycofaj ofertę | 1440x900 | base | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Dialog 560x302
  - 124:10524 | SCR-220 · Dark | 1440x900 | dark | sidebar-shell
  - 127:13405 | SCR-220 · Tablet | 1024x900 | tablet | sidebar-shell
  - 132:28304 | SCR-220 · Stan E1 | 1440x900 | state E1 | sidebar-shell
  - 132:28513 | SCR-220 · Stan S1 | 1440x900 | state S1 | sidebar-shell
### SCR-221 Odpowiedź na kontrpropozycję  (section 55:2538)
  - [text] 55:2539 'caption · SCR-221'
  - 55:2249 | SCR-221 Odpowiedź na kontrpropozycję | 1440x900 | base | sidebar-shell
  - 124:10580 | SCR-221 · Dark | 1440x900 | dark | sidebar-shell
  - 127:13812 | SCR-221 · Tablet | 1024x900 | tablet | sidebar-shell
  - 132:28714 | SCR-221 · Stan X1 | 1440x900 | state X1 | sidebar-shell
  - 132:28930 | SCR-221 · Stan X2 | 1440x900 | state X2 | sidebar-shell
  - 132:29146 | SCR-221 · Stan S1 | 1440x900 | state S1 | sidebar-shell
### SCR-202 Moje oferty  (section 58:2319)
  - [text] 58:2320 'caption · SCR-202'
  - 58:1714 | SCR-202 Moje oferty | 1440x900 | base | sidebar-shell
  - 118:9823 | DLG-203 Wstrzymaj lub archiwizuj ofertę | 1440x900 | base | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Dialog 560x394
  - 124:6797 | SCR-202 · Dark | 1440x900 | dark | sidebar-shell
  - 127:7958 | SCR-202 · Tablet | 1024x900 | tablet | sidebar-shell
  - 132:15887 | SCR-202 · Stan E1 | 1440x900 | state E1 | sidebar-shell
  - 132:16148 | SCR-202 · Stan S1 | 1440x900 | state S1 | sidebar-shell
### SCR-206 Nowy produkt — wyszukaj  (section 58:2607)
  - [text] 58:2608 'caption · SCR-206'
  - 58:2321 | SCR-206 Nowy produkt — wyszukaj | 1440x900 | base | sidebar-shell
  - 94:5934 | DLG-207 Skaner kodów | 1440x900 | base | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Dialog 560x626
  - 124:6952 | SCR-206 · Dark | 1440x900 | dark | sidebar-shell
  - 127:8983 | SCR-206 · Tablet | 1024x900 | tablet | sidebar-shell
  - 132:18392 | SCR-206 · Stan S1 | 1440x900 | state S1 | sidebar-shell
  - 132:18592 | SCR-206 · Stan S2 | 1440x900 | state S2 | sidebar-shell
  - 132:18792 | SCR-206 · Stan E1 | 1440x900 | state E1 | sidebar-shell
  - 132:22008 | DLG-207 · Stan X1 | 1440x900 | state X1 | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Dialog 560x626
  - 132:22192 | DLG-207 · Stan S1 | 1440x900 | state S1 | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Dialog 560x626
### SCR-207 Nowy produkt — oferta do istniejącego  (section 58:2955)
  - [text] 58:2956 'caption · SCR-207'
  - 59:3990 | SCR-207 Nowy produkt — oferta do istniejącego | 1440x900 | base | sidebar-shell
  - 124:7006 | SCR-207 · Dark | 1440x900 | dark | sidebar-shell
  - 127:9318 | SCR-207 · Tablet | 1024x900 | tablet | sidebar-shell
  - 132:19000 | SCR-207 · Stan X1 | 1440x900 | state X1 | sidebar-shell
### SCR-208 Nowy produkt — zgłoszenie  (section 58:3360)
  - [text] 58:3361 'caption · SCR-208'
  - 59:4322 | SCR-208 Nowy produkt — zgłoszenie | 1440x1072 | base | sidebar-shell
  - 59:4718 | DRW-201 Podobne produkty | 1440x1072 | base | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Sheet 560x1072
  - 118:10363 | DLG-206 Produkt z tym GTIN już istnieje | 1440x1072 | base | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Dialog 560x302
  - 124:7085 | SCR-208 · Dark | 1440x1072 | dark | sidebar-shell
  - 127:9691 | SCR-208 · Tablet | 1024x1072 | tablet | sidebar-shell
  - 132:19240 | SCR-208 · Stan X1 | 1440x1072 | state X1 | sidebar-shell
  - 132:21452 | SCR-208 · Stan X2 | 1440x1072 | state X2 | sidebar-shell
  - 132:21730 | SCR-208 · Stan X3 | 1440x1072 | state X3 | sidebar-shell
### SCR-209 Nowy produkt — ceny  (section 58:4209)
  - [text] 58:4210 'caption · SCR-209'
  - 61:3990 | SCR-209 Nowy produkt — ceny | 1440x992 | base | sidebar-shell
  - 124:7190 | SCR-209 · Dark | 1440x992 | dark | sidebar-shell
  - 127:10131 | SCR-209 · Tablet | 1024x992 | tablet | sidebar-shell
  - 132:22373 | SCR-209 · Stan X1 | 1440x992 | state X1 | sidebar-shell
  - 132:22602 | SCR-209 · Stan S1 | 1440x992 | state S1 | sidebar-shell
### SCR-210 Nowy produkt — stany  (section 58:4498)
  - [text] 58:4499 'caption · SCR-210'
  - 59:5520 | SCR-210 Nowy produkt — stany | 1440x900 | base | sidebar-shell
  - 124:9980 | SCR-210 · Dark | 1440x900 | dark | sidebar-shell
  - 127:10577 | SCR-210 · Tablet | 1024x900 | tablet | sidebar-shell
  - 132:22831 | SCR-210 · Stan X1 | 1440x900 | state X1 | sidebar-shell
### SCR-211 Nowy produkt — podsumowanie  (section 58:4819)
  - [text] 58:4820 'caption · SCR-211'
  - 59:5807 | SCR-211 Nowy produkt — podsumowanie | 1440x900 | base | sidebar-shell
  - 124:10022 | SCR-211 · Dark | 1440x900 | dark | sidebar-shell
  - 127:10892 | SCR-211 · Tablet | 1024x900 | tablet | sidebar-shell
  - 132:23036 | SCR-211 · Stan S1 | 1440x900 | state S1 | sidebar-shell
  - 132:23273 | SCR-211 · Stan S2 | 1440x900 | state S2 | sidebar-shell
  - 132:23511 | SCR-211 · Stan S3 | 1440x900 | state S3 | sidebar-shell
### SCR-212 Zgłoszenia produktów  (section 58:5178)
  - [text] 58:5179 'caption · SCR-212'
  - 58:4821 | SCR-212 Zgłoszenia produktów | 1440x900 | base | sidebar-shell
  - 132:23749 | SCR-212 · Stan E1 | 1440x900 | state E1 | sidebar-shell
  - 132:23951 | SCR-212 · Stan S1 | 1440x900 | state S1 | sidebar-shell
### SCR-214 Zamówienie sprzedaży — szczegóły  (section 70:4453)
  - [text] 70:4454 'caption · SCR-214'
  - 70:3990 | SCR-214 Zamówienie sprzedaży — szczegóły | 1440x1000 | base | sidebar-shell
  - 94:5480 | DLG-209 Odpowiedź na spór | 1440x1000 | base | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Dialog 720x664
  - 118:10760 | DLG-208 Anuluj zamówienie (sprzedawca) | 1440x1000 | base | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Dialog 560x458
  - 124:10166 | SCR-214 · Dark | 1440x1000 | dark | sidebar-shell
  - 127:11690 | SCR-214 · Tablet | 1024x1000 | tablet | sidebar-shell
  - 132:24400 | SCR-214 · Stan S1 | 1440x1000 | state S1 | sidebar-shell
  - 132:24650 | SCR-214 · Stan S2 | 1440x1000 | state S2 | sidebar-shell
  - 132:24900 | SCR-214 · Stan S3 | 1440x1000 | state S3 | sidebar-shell
### SCR-223 Rentowność zamówienia  (section 70:4833)
  - [text] 70:4834 'caption · SCR-223'
  - 70:4455 | SCR-223 Rentowność zamówienia | 1440x900 | base | sidebar-shell
  - 124:13133 | SCR-223 · Dark | 1440x900 | dark | sidebar-shell
  - 127:14597 | SCR-223 · Tablet | 1024x900 | tablet | sidebar-shell
  - 132:29834 | SCR-223 · Stan S1 | 1440x900 | state S1 | sidebar-shell
### SCR-226 Finanse sprzedawcy  (section 94:4982)
  - [text] 94:4983 'caption · SCR-226'
  - 94:4514 | SCR-226 Finanse sprzedawcy | 1440x900 | base | sidebar-shell
  - 94:4984 | DLG-214 Zarejestruj przelew | 1440x900 | base | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Dialog 560x628
  - 132:30441 | SCR-226 · Stan E1 | 1440x900 | state E1 | sidebar-shell
  - 132:30660 | DLG-214 · Stan X1 | 1440x900 | state X1 | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Dialog 560x608
### SCR-201 Pulpit sprzedaży  (section 102:10261)
  - [text] 102:10262 'caption · SCR-201'
  - 102:9823 | SCR-201 Pulpit sprzedaży | 1440x936 | base | sidebar-shell
  - 132:15392 | SCR-201 · Stan S1 | 1440x936 | state S1 | sidebar-shell
  - 132:15668 | SCR-201 · Stan S2 | 1440x936 | state S2 | sidebar-shell
### SCR-222 Rentowność  (section 102:10686)
  - [text] 102:10687 'caption · SCR-222'
  - 102:10263 | SCR-222 Rentowność | 1440x1000 | base | sidebar-shell
  - 124:10655 | SCR-222 · Dark | 1440x1000 | dark | sidebar-shell
  - 127:14153 | SCR-222 · Tablet | 1024x1000 | tablet | sidebar-shell
  - 132:29362 | SCR-222 · Stan E1 | 1440x1000 | state E1 | sidebar-shell
  - 132:29602 | SCR-222 · Stan S1 | 1440x1000 | state S1 | sidebar-shell
### SCR-227 Ocena sprzedawcy  (section 102:10932)
  - [text] 102:10933 'caption · SCR-227'
  - 102:10688 | SCR-227 Ocena sprzedawcy | 1440x900 | base | sidebar-shell
  - 132:30887 | SCR-227 · Stan S1 | 1440x900 | state S1 | sidebar-shell
  - 132:31112 | SCR-227 · Stan S2 | 1440x900 | state S2 | sidebar-shell
  - 132:31337 | SCR-227 · Stan S3 | 1440x900 | state S3 | sidebar-shell
### SCR-224 Analiza ABC/XYZ  (section 102:11331)
  - [text] 102:11332 'caption · SCR-224'
  - 102:10934 | SCR-224 Analiza ABC/XYZ | 1440x900 | base | sidebar-shell
  - 132:30044 | SCR-224 · Stan E1 | 1440x900 | state E1 | sidebar-shell
### SCR-203 Oferta — szczegóły  (section 102:11665)
  - [text] 102:11666 'caption · SCR-203'
  - 102:11333 | SCR-203 Oferta — szczegóły | 1440x900 | base | sidebar-shell
  - 102:11667 | DLG-201 Progi cenowe | 1440x900 | base | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Dialog 560x646
  - 102:12131 | DLG-202 Nadpisanie marży | 1440x900 | base | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Dialog 560x592
  - 124:6873 | SCR-203 · Dark | 1440x900 | dark | sidebar-shell
  - 127:8611 | SCR-203 · Tablet | 1024x900 | tablet | sidebar-shell
  - 132:16401 | SCR-203 · Stan X1 | 1440x900 | state X1 | sidebar-shell
  - 132:16614 | SCR-203 · Stan S1 | 1440x900 | state S1 | sidebar-shell
  - 132:16827 | SCR-203 · Stan X2 | 1440x900 | state X2 | sidebar-shell
  - 132:17040 | DLG-201 · Stan X1 | 1440x900 | state X1 | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Dialog 560x626
  - 132:17360 | DLG-202 · Stan S1 | 1440x900 | state S1 | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Dialog 560x696
### SCR-204 Cenniki  (section 102:12845)
  - [text] 102:12846 'caption · SCR-204'
  - 102:12506 | SCR-204 Cenniki | 1440x900 | base | sidebar-shell
  - 102:12847 | DLG-204 Cennik | 1440x900 | base | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Dialog 720x616
  - 132:17588 | SCR-204 · Stan E1 | 1440x900 | state E1 | sidebar-shell
  - 132:17788 | DLG-204 · Stan X1 | 1440x900 | state X1 | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Dialog 720x596
### SCR-205 Reguły narzutu  (section 102:13576)
  - [text] 102:13577 'caption · SCR-205'
  - 102:13294 | SCR-205 Reguły narzutu | 1440x900 | base | sidebar-shell
  - 102:13578 | DLG-205 Reguła narzutu | 1440x900 | base | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Dialog 560x544
  - 132:18010 | SCR-205 · Stan E1 | 1440x900 | state E1 | sidebar-shell
  - 132:18200 | DLG-205 · Stan X1 | 1440x900 | state X1 | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Dialog 560x628
### SCR-215 Umowy cenowe  (section 102:14209)
  - [text] 102:14210 'caption · SCR-215'
  - 102:13915 | SCR-215 Umowy cenowe | 1440x900 | base | sidebar-shell
  - 102:14211 | DLG-210 Umowa cenowa | 1440x900 | base | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Dialog 560x486
  - 132:25150 | SCR-215 · Stan E1 | 1440x900 | state E1 | sidebar-shell
  - 132:25339 | DLG-210 · Stan X1 | 1440x900 | state X1 | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Dialog 560x570
### SCR-213 Zamówienia sprzedaży  (section 118:9322)
  - [text] 118:9323 'caption · SCR-213'
  - 118:8873 | SCR-213 Zamówienia sprzedaży | 1440x900 | base | sidebar-shell
  - 124:10096 | SCR-213 · Dark | 1440x900 | dark | sidebar-shell
  - 127:11248 | SCR-213 · Tablet | 1024x900 | tablet | sidebar-shell
  - 132:24145 | SCR-213 · Stan E1 | 1440x900 | state E1 | sidebar-shell
### SCR-216 Umowa — szczegóły  (section 118:9639)
  - [text] 118:9640 'caption · SCR-216'
  - 118:9324 | SCR-216 Umowa — szczegóły | 1440x900 | base | sidebar-shell
### SCR-225 Prognoza popytu  (section 118:9821)
  - [text] 118:9822 'caption · SCR-225'
  - 118:9641 | SCR-225 Prognoza popytu | 1440x900 | base | sidebar-shell
  - 132:30284 | SCR-225 · Stan S1 | 1440x900 | state S1 | sidebar-shell
### Toasts · prototyp  (section 134:78188)
  - 134:78189 | TOAST · Zapisano cenę | 356x50 | base | -
  - 134:78199 | TOAST · Zapisano progi | 356x50 | base | -
  - 134:78209 | TOAST · Cena zapisana z nadpisaniem marży | 356x50 | base | -
  - 134:78219 | TOAST · Oferta wstrzymana | 356x50 | base | -
  - 134:78229 | TOAST · Oferta zarchiwizowana | 356x50 | base | -
  - 134:78239 | TOAST · Zapisano cennik | 356x50 | base | -
  - 134:78249 | TOAST · Przeliczono 34 oferty | 356x50 | base | -
  - 134:78259 | TOAST · Zapisano regułę | 356x50 | base | -
  - 134:78269 | TOAST · Pobieranie: Eksport CSV | 356x50 | base | -
  - 134:78280 | TOAST · Zamówienie anulowane | 356x50 | base | -
  - 134:78290 | TOAST · Wysłano odpowiedź | 356x50 | base | -
  - 134:78300 | TOAST · Zapisano umowę | 356x50 | base | -
  - 134:78310 | TOAST · Wysłano pytanie | 356x50 | base | -
  - 134:78320 | TOAST · Zapisano szkic oferty | 356x50 | base | -
  - 134:78330 | TOAST · Dodano zamiennik | 356x50 | base | -
  - 134:78340 | TOAST · Oferta wycofana | 356x50 | base | -
  - 134:78350 | TOAST · Zarejestrowano płatność 1 000,00 zł | 356x50 | base | -

_Counts: {'sections': 28, 'frames': 149, 'base': 27, 'dark': 17, 'state': 56, 'overlay': 23, 'tablet': 17, 'toast': 17}; distinct IDs: 42_

## Page 1:8 03 Magazyn (Warehouse)

### SCR-316 Do realizacji  (section 41:2172)
  - [text] 41:2173 'caption · SCR-316'
  - 44:4749 | SCR-316 Do realizacji | 1440x900 | base | sidebar-shell
  - 124:13719 | SCR-316 · Dark | 1440x900 | dark | sidebar-shell
  - 127:18167 | SCR-316 · Tablet | 1024x900 | tablet | sidebar-shell
  - 132:41612 | SCR-316 · Stan E1 | 1440x900 | state E1 | sidebar-shell
  - 132:41850 | SCR-316 · Stan S1 | 1440x900 | state S1 | sidebar-shell
### SCR-317 Kompletacja zamówienia  (section 41:2659)
  - [text] 41:2660 'caption · SCR-317'
  - 44:5185 | SCR-317 Kompletacja zamówienia | 1440x900 | base | sidebar-shell
  - 44:5668 | DLG-314 Potwierdź gotowość | 1440x900 | base | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Dialog 400x346
  - 69:4256 | DLG-313 Zmień partię | 1440x900 | base | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Dialog 560x620
  - 124:13793 | SCR-317 · Dark | 1440x900 | dark | sidebar-shell
  - 127:18624 | SCR-317 · Tablet | 1024x900 | tablet | sidebar-shell
  - 132:42080 | SCR-317 · Stan S1 | 1440x900 | state S1 | sidebar-shell
  - 132:42351 | SCR-317 · Stan S2 | 1440x900 | state S2 | sidebar-shell
### SCR-306 Dokumenty magazynowe  (section 67:1554)
  - [text] 67:1555 'caption · SCR-306'
  - 67:1004 | SCR-306 Dokumenty magazynowe | 1440x900 | base | sidebar-shell
  - 124:13406 | SCR-306 · Dark | 1440x900 | dark | sidebar-shell
  - 127:16599 | SCR-306 · Tablet | 1024x900 | tablet | sidebar-shell
  - 132:34912 | SCR-306 · Stan E1 | 1440x900 | state E1 | sidebar-shell
### SCR-307 Przyjęcie zewnętrzne (PZ)  (section 67:1943)
  - [text] 67:1944 'caption · SCR-307'
  - 68:1511 | SCR-307 Przyjęcie zewnętrzne (PZ) | 1440x1072 | base | sidebar-shell
  - 68:2033 | DLG-305 Pozycja PZ | 1440x1072 | base | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Dialog 560x482
  - 68:2593 | DLG-306 Koszt dodatkowy | 1440x1072 | base | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Dialog 720x586
  - 68:3171 | DLG-307 Zatwierdź dokument | 1440x1072 | base | sidebar-shell | OVERLAY CLONE: base screen + Scrim + AlertDialog 440x220
  - 124:13497 | SCR-307 · Dark | 1440x1072 | dark | sidebar-shell
  - 127:17116 | SCR-307 · Tablet | 1024x1072 | tablet | sidebar-shell
  - 132:35202 | SCR-307 · Stan X1 | 1440x1072 | state X1 | sidebar-shell
  - 132:35469 | SCR-307 · Stan X2 | 1440x1072 | state X2 | sidebar-shell
  - 132:35736 | DLG-307 · Stan X1 | 1440x1072 | state X1 | sidebar-shell | OVERLAY CLONE: base screen + Scrim + AlertDialog 440x220
- (top-level instance) 68:3802 'DocumentNumber' 208x24
### SCR-310 Dokument — szczegóły  (section 68:4123)
  - [text] 68:4124 'caption · SCR-310'
  - 68:3627 | SCR-310 Dokument — szczegóły | 1440x900 | base | sidebar-shell
  - 124:13616 | SCR-310 · Dark | 1440x900 | dark | sidebar-shell
  - 127:17657 | SCR-310 · Tablet | 1024x900 | tablet | sidebar-shell
  - 132:36480 | SCR-310 · Stan S1 | 1440x900 | state S1 | sidebar-shell
  - 132:36731 | SCR-310 · Stan S2 | 1440x900 | state S2 | sidebar-shell
### SCR-309 Korekta kosztu (PZK)  (section 68:5154)
  - [text] 68:5155 'caption · SCR-309'
  - 68:4811 | SCR-309 Korekta kosztu (PZK) | 1440x900 | base | sidebar-shell
  - 132:36253 | SCR-309 · Stan S1 | 1440x900 | state S1 | sidebar-shell
### SCR-304 Partia — śledzenie  (section 68:5630)
  - [text] 68:5631 'caption · SCR-304'
  - 69:4744 | SCR-304 Partia — śledzenie | 1440x1024 | base | sidebar-shell
  - 119:8872 | DLG-303 Zablokuj partię | 1440x1024 | base | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Dialog 560x606
  - 119:9353 | DLG-304 Wycofanie partii | 1440x1024 | base | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Dialog 720x423
  - 124:13339 | SCR-304 · Dark | 1440x1024 | dark | sidebar-shell
  - 127:16079 | SCR-304 · Tablet | 1024x1024 | tablet | sidebar-shell
  - 132:34482 | SCR-304 · Stan S1 | 1440x1024 | state S1 | sidebar-shell
  - 132:34697 | SCR-304 · Stan S2 | 1440x1024 | state S2 | sidebar-shell
### SCR-318 Załadunki  (section 74:10275)
  - [text] 74:10276 'caption · SCR-318'
  - 74:9786 | SCR-318 Załadunki | 1440x944 | base | sidebar-shell
  - 119:10864 | DLG-315 Inna godzina załadunku | 1440x944 | base | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Dialog 560x536
  - 124:13916 | SCR-318 · Dark | 1440x944 | dark | sidebar-shell
  - 127:19112 | SCR-318 · Tablet | 1024x944 | tablet | sidebar-shell
  - 132:42621 | SCR-318 · Stan E1 | 1440x944 | state E1 | sidebar-shell
  - 132:42850 | SCR-318 · Stan X1 | 1440x944 | state X1 | sidebar-shell
  - 132:43071 | SCR-318 · Stan S1 | 1440x944 | state S1 | sidebar-shell
  - 132:43292 | DLG-315 · Stan X1 | 1440x944 | state X1 | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Dialog 560x516
### SCR-319 Załadunek — slot  (section 74:10785)
  - [text] 74:10786 'caption · SCR-319'
  - 74:10277 | SCR-319 Załadunek — slot | 1440x1024 | base | sidebar-shell
  - 74:10787 | DLG-316 Podpisy przy załadunku | 1440x1024 | base | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Dialog 560x570
  - 124:17064 | SCR-319 · Dark | 1440x1024 | dark | sidebar-shell
  - 127:19618 | SCR-319 · Tablet | 1024x1024 | tablet | sidebar-shell
  - 132:43507 | SCR-319 · Stan X1 | 1440x1024 | state X1 | sidebar-shell
  - 132:43720 | SCR-319 · Stan X2 | 1440x1024 | state X2 | sidebar-shell
  - 132:43933 | SCR-319 · Stan X3 | 1440x1024 | state X3 | sidebar-shell
  - 132:44146 | SCR-319 · Stan S1 | 1440x1024 | state S1 | sidebar-shell
  - 132:44359 | DLG-316 · Stan S1 | 1440x1024 | state S1 | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Dialog 560x654
### SCR-311 Inwentaryzacje  (section 100:5476)
  - [text] 100:5477 'caption · SCR-311'
  - 100:5162 | SCR-311 Inwentaryzacje | 1440x900 | base | sidebar-shell
  - 100:5478 | DLG-308 Nowa inwentaryzacja | 1440x900 | base | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Dialog 560x440
  - 132:36982 | SCR-311 · Stan E1 | 1440x900 | state E1 | sidebar-shell
### SCR-312 Arkusz spisu  (section 100:6222)
  - [text] 100:6223 'caption · SCR-312'
  - 100:5800 | SCR-312 Arkusz spisu | 1440x900 | base | sidebar-shell
  - 100:6224 | DLG-309 Zatwierdź inwentaryzację | 1440x900 | base | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Dialog 560x395
  - 132:37183 | SCR-312 · Stan X1 | 1440x900 | state X1 | sidebar-shell
  - 132:37413 | SCR-312 · Stan S1 | 1440x900 | state S1 | sidebar-shell
  - 132:37642 | SCR-312 · Stan S2 | 1440x900 | state S2 | sidebar-shell
### SCR-313 Przesunięcia  (section 100:6944)
  - [text] 100:6945 'caption · SCR-313'
  - 100:6614 | SCR-313 Przesunięcia | 1440x900 | base | sidebar-shell
  - 100:6946 | DLG-310 Nowe przesunięcie | 1440x900 | base | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Dialog 560x554
  - 132:37871 | SCR-313 · Stan E1 | 1440x900 | state E1 | sidebar-shell
  - 132:40932 | DLG-310 · Stan X1 | 1440x900 | state X1 | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Dialog 560x534
### SCR-315 Rebalansowanie  (section 100:7606)
  - [text] 100:7607 'caption · SCR-315'
  - 100:7338 | SCR-315 Rebalansowanie | 1440x900 | base | sidebar-shell
  - 100:7608 | DLG-311 Akceptuj rebalansowanie | 1440x900 | base | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Dialog 560x331
  - 100:7901 | DRW-301 Progi rebalansowania | 1440x900 | base | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Sheet 480x900
  - 119:10564 | DLG-312 Odrzuć propozycję | 1440x900 | base | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Dialog 560x426
  - 132:41146 | SCR-315 · Stan E1 | 1440x900 | state E1 | sidebar-shell
  - 132:41383 | SCR-315 · Stan X1 | 1440x900 | state X1 | sidebar-shell
### SCR-314 Przesunięcie — szczegóły  (section 100:8563)
  - [text] 100:8564 'caption · SCR-314'
  - 100:8240 | SCR-314 Przesunięcie — szczegóły | 1440x900 | base | sidebar-shell
  - 132:38077 | SCR-314 · Stan S1 | 1440x900 | state S1 | sidebar-shell
  - 132:40532 | SCR-314 · Stan S2 | 1440x900 | state S2 | sidebar-shell
  - 132:40732 | SCR-314 · Stan S3 | 1440x900 | state S3 | sidebar-shell
### SCR-302 Stany magazynowe  (section 100:8991)
  - [text] 100:8992 'caption · SCR-302'
  - 100:8565 | SCR-302 Stany magazynowe | 1440x900 | base | sidebar-shell
  - 100:8993 | DLG-302 Punkt zamawiania | 1440x900 | base | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Dialog 560x388
  - 124:13200 | SCR-302 · Dark | 1440x900 | dark | sidebar-shell
  - 127:14996 | SCR-302 · Tablet | 1024x900 | tablet | sidebar-shell
  - 132:33611 | SCR-302 · Stan E1 | 1440x900 | state E1 | sidebar-shell
  - 132:33891 | SCR-302 · Stan S1 | 1440x900 | state S1 | sidebar-shell
### SCR-301 Magazyny  (section 119:8431)
  - [text] 119:8432 'caption · SCR-301'
  - 120:10423 | SCR-301 Magazyny | 1440x900 | base | sidebar-shell
  - 120:10794 | DLG-301 Magazyn | 1440x900 | base | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Dialog 720x494
  - 132:31562 | SCR-301 · Stan E1 | 1440x900 | state E1 | sidebar-shell
  - 132:31843 | SCR-301 · Stan X1 | 1440x900 | state X1 | sidebar-shell
  - 132:33396 | DLG-301 · Stan X1 | 1440x900 | state X1 | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Dialog 720x578
### SCR-303 Partie  (section 119:8870)
  - [text] 119:8871 'caption · SCR-303'
  - 119:8433 | SCR-303 Partie | 1440x900 | base | sidebar-shell
  - 124:13281 | SCR-303 · Dark | 1440x900 | dark | sidebar-shell
  - 127:15594 | SCR-303 · Tablet | 1024x900 | tablet | sidebar-shell
  - 132:34163 | SCR-303 · Stan E1 | 1440x900 | state E1 | sidebar-shell
### SCR-305 Śledzenie zamówienia wstecz  (section 119:10240)
  - [text] 119:10241 'caption · SCR-305'
  - 119:9898 | SCR-305 Śledzenie zamówienia wstecz | 1440x900 | base | sidebar-shell
### SCR-308 Dokument RW / PW / MM  (section 119:10562)
  - [text] 119:10563 'caption · SCR-308'
  - 119:10242 | SCR-308 Dokument RW / PW / MM | 1440x900 | base | sidebar-shell
  - 132:36032 | SCR-308 · Stan X1 | 1440x900 | state X1 | sidebar-shell
### Toasts · prototyp  (section 134:105553)
  - 134:105554 | TOAST · Zapisano magazyn | 356x50 | base | -
  - 134:105564 | TOAST · Zapisano punkt zamawiania | 356x50 | base | -
  - 134:105574 | TOAST · Pobieranie: Eksport śladu | 356x50 | base | -
  - 134:105585 | TOAST · Partia zablokowana | 356x50 | base | -
  - 134:105595 | TOAST · Pobieranie: Pobierz listę odbiorców | 356x50 | base | -
  - 134:105606 | TOAST · Pobieranie: Eksport CSV | 356x50 | base | -
  - 134:105617 | TOAST · Zapisano szkic PZ | 356x50 | base | -
  - 134:105627 | TOAST · Dodano pozycję | 356x50 | base | -
  - 134:105637 | TOAST · Dodano koszt | 356x50 | base | -
  - 134:105647 | TOAST · Zapisano | 356x50 | base | -
  - 134:105657 | TOAST · Utworzono INW/… | 356x50 | base | -
  - 134:105667 | TOAST · Przyjęto — MM+ zaksięgowane | 356x50 | base | -
  - 134:105677 | TOAST · Wysłano do planowania | 356x50 | base | -
  - 134:105687 | TOAST · Odrzucono propozycję | 356x50 | base | -
  - 134:105697 | TOAST · Zapisano progi | 356x50 | base | -
  - 134:105707 | TOAST · Zmieniono partię | 356x50 | base | -
  - 134:105717 | TOAST · Przesyłka gotowa do odbioru | 356x50 | base | -
  - 134:105727 | TOAST · Slot potwierdzony | 356x50 | base | -
  - 134:105737 | TOAST · Wysłano prośbę | 356x50 | base | -
  - 134:105747 | TOAST · Załadunek zakończony — WZ utworzone | 356x50 | base | -

_Counts: {'sections': 20, 'frames': 116, 'base': 19, 'dark': 10, 'state': 40, 'overlay': 22, 'tablet': 10, 'toast': 20}; distinct IDs: 36_

## Page 1:9 04 Logistyka

### SCR-402 Planowanie tras  (section 41:3642)
  - [text] 41:3643 'caption · SCR-402'
  - 44:2501 | SCR-402 Planowanie tras | 1440x1040 | base | sidebar-shell
  - 73:1144 | DLG-401 Parametry przebiegu | 1440x1040 | base | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Dialog 560x370
  - 124:17197 | SCR-402 · Dark | 1440x1040 | dark | sidebar-shell
  - 127:20739 | SCR-402 · Tablet | 1024x1040 | tablet | sidebar-shell
  - 132:47893 | SCR-402 · Stan E1 | 1440x1040 | state E1 | sidebar-shell
### SCR-403 Wynik planowania  (section 41:4090)
  - [text] 41:4091 'caption · SCR-403'
  - 44:2983 | SCR-403 Wynik planowania | 1440x900 | base | sidebar-shell
  - 44:3413 | DLG-403 Zatwierdź plan | 1440x900 | base | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Dialog 560x350
  - 74:3866 | DRW-401 Rejs — szczegóły | 1440x900 | base | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Sheet 880x900
  - 106:4138 | DLG-402 Odrzuć plan | 1440x900 | base | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Dialog 560x406
  - 124:17296 | SCR-403 · Dark | 1440x900 | dark | sidebar-shell
  - 127:21253 | SCR-403 · Tablet | 1024x900 | tablet | sidebar-shell
  - 132:48138 | SCR-403 · Stan S1 | 1440x900 | state S1 | sidebar-shell
  - 132:48360 | SCR-403 · Stan S2 | 1440x900 | state S2 | sidebar-shell
  - 132:48581 | SCR-403 · Stan S3 | 1440x900 | state S3 | sidebar-shell
  - 132:48803 | SCR-403 · Stan X1 | 1440x900 | state X1 | sidebar-shell
  - 132:49025 | SCR-403 · Stan S4 | 1440x900 | state S4 | sidebar-shell
  - 132:49247 | DRW-401 · Stan X1 | 1440x900 | state X1 | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Sheet 880x900
### DRW-401 Rejs — szczegóły  (section 73:3016)
  - [text] 73:3017 'caption · DRW-401'
  - 74:4535 | DLG-405 Kierowca i pojazd | 1440x900 | base | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Dialog 560x420
  - 74:5228 | DLG-404 Naruszenie ograniczeń | 1440x900 | base | sidebar-shell | OVERLAY CLONE: base screen + Scrim + AlertDialog 440x220
  - 132:49500 | DLG-405 · Stan X1 | 1440x900 | state X1 | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Dialog 560x420
### SCR-406 Kurs — szczegóły  (section 73:4166)
  - [text] 73:4167 'caption · SCR-406'
  - 73:3669 | SCR-406 Kurs — szczegóły | 1440x960 | base | sidebar-shell
  - 124:17427 | SCR-406 · Dark | 1440x960 | dark | sidebar-shell
  - 127:22153 | SCR-406 · Tablet | 1024x960 | tablet | sidebar-shell
  - 132:50275 | SCR-406 · Stan S1 | 1440x960 | state S1 | sidebar-shell
  - 132:50507 | SCR-406 · Stan S2 | 1440x960 | state S2 | sidebar-shell
  - 132:50738 | SCR-406 · Stan S3 | 1440x960 | state S3 | sidebar-shell
### SCR-416 Dokumenty przewozowe  (section 73:4513)
  - [text] 73:4514 'caption · SCR-416'
  - 73:4168 | SCR-416 Dokumenty przewozowe | 1440x900 | base | sidebar-shell
  - 132:52213 | SCR-416 · Stan E1 | 1440x900 | state E1 | sidebar-shell
### SCR-401 Raporty logistyki  (section 73:4958)
  - [text] 73:4959 'caption · SCR-401'
  - 73:4515 | SCR-401 Raporty logistyki | 1440x984 | base | sidebar-shell
  - 124:17129 | SCR-401 · Dark | 1440x984 | dark | sidebar-shell
  - 127:20158 | SCR-401 · Tablet | 1024x984 | tablet | sidebar-shell
  - 132:44563 | SCR-401 · Stan E1 | 1440x984 | state E1 | sidebar-shell
  - 132:44839 | SCR-401 · Stan S1 | 1440x984 | state S1 | sidebar-shell
### SCR-414 Przesunięcia w puli  (section 102:4271)
  - [text] 102:4272 'caption · SCR-414'
  - 102:3866 | SCR-414 Przesunięcia w puli | 1440x900 | base | sidebar-shell
  - 132:51835 | SCR-414 · Stan X1 | 1440x900 | state X1 | sidebar-shell
### SCR-404 Pula przesyłek  (section 106:5033)
  - [text] 106:5034 'caption · SCR-404'
  - 106:4580 | SCR-404 Pula przesyłek | 1440x900 | base | sidebar-shell
  - 132:49780 | SCR-404 · Stan E1 | 1440x900 | state E1 | sidebar-shell
### SCR-405 Kursy  (section 106:5432)
  - [text] 106:5433 'caption · SCR-405'
  - 106:5035 | SCR-405 Kursy | 1440x900 | base | sidebar-shell
  - 124:17367 | SCR-405 · Dark | 1440x900 | dark | sidebar-shell
  - 127:21740 | SCR-405 · Tablet | 1024x900 | tablet | sidebar-shell
  - 132:50025 | SCR-405 · Stan E1 | 1440x900 | state E1 | sidebar-shell
### SCR-407 Mapa na żywo  (section 106:5733)
  - [text] 106:5734 'caption · SCR-407'
  - 106:5434 | SCR-407 Mapa na żywo | 1440x900 | base | sidebar-shell
  - 132:50970 | SCR-407 · Stan S1 | 1440x900 | state S1 | sidebar-shell
### SCR-408 Flota  (section 106:6040)
  - [text] 106:6041 'caption · SCR-408'
  - 106:5735 | SCR-408 Flota | 1440x900 | base | sidebar-shell
  - 106:6042 | DLG-406 Pojazd | 1440x900 | base | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Dialog 560x392
  - 132:51151 | SCR-408 · Stan E1 | 1440x900 | state E1 | sidebar-shell
### SCR-409 Pojazd — szczegóły  (section 106:6698)
  - [text] 106:6699 'caption · SCR-409'
  - 106:6365 | SCR-409 Pojazd — szczegóły | 1440x900 | base | sidebar-shell
### SCR-410 Typy pojazdów  (section 106:7006)
  - [text] 106:7007 'caption · SCR-410'
  - 106:6700 | SCR-410 Typy pojazdów | 1440x900 | base | sidebar-shell
  - 106:7008 | DLG-407 Typ pojazdu | 1440x900 | base | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Dialog 560x514
### SCR-411 Kierowcy  (section 106:7722)
  - [text] 106:7723 'caption · SCR-411'
  - 106:7411 | SCR-411 Kierowcy | 1440x900 | base | sidebar-shell
  - 106:7724 | DLG-408 Kierowca | 1440x900 | base | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Dialog 560x470
  - 132:51347 | SCR-411 · Stan E1 | 1440x900 | state E1 | sidebar-shell
### SCR-412 Bazy (depoty)  (section 106:8301)
  - [text] 106:8302 'caption · SCR-412'
  - 106:8048 | SCR-412 Bazy (depoty) | 1440x900 | base | sidebar-shell
  - 106:8303 | DLG-409 Baza | 1440x900 | base | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Dialog 560x414
### SCR-413 Doki i sloty  (section 106:8997)
  - [text] 106:8998 'caption · SCR-413'
  - 106:8607 | SCR-413 Doki i sloty | 1440x900 | base | sidebar-shell
  - 132:51542 | SCR-413 · Stan X1 | 1440x900 | state X1 | sidebar-shell
### SCR-415 Przesyłki zagrożone  (section 106:9256)
  - [text] 106:9257 'caption · SCR-415'
  - 106:8999 | SCR-415 Przesyłki zagrożone | 1440x900 | base | sidebar-shell
  - 106:9258 | DLG-410 Działanie dla przesyłki | 1440x900 | base | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Dialog 560x536
  - 132:52031 | SCR-415 · Stan E1 | 1440x900 | state E1 | sidebar-shell
### SCR-418 Ustawienia planowania  (section 106:9926)
  - [text] 106:9927 'caption · SCR-418'
  - 106:9739 | SCR-418 Ustawienia planowania | 1440x900 | base | sidebar-shell
### SCR-417 Huby przeładunkowe  (section 106:10100)
  - [text] 106:10101 'caption · SCR-417'
  - 106:9928 | SCR-417 Huby przeładunkowe | 1440x900 | base | sidebar-shell
  - 132:55063 | SCR-417 · Stan S1 | 1440x900 | state S1 | sidebar-shell
### Toasts · prototyp  (section 134:122835)
  - 134:122836 | TOAST · Pobieranie: Eksport CSV | 356x50 | base | -
  - 134:122847 | TOAST · Plan odrzucony | 356x50 | base | -
  - 134:122857 | TOAST · Plan zatwierdzony — 4 kursy | 356x50 | base | -
  - 134:122867 | TOAST · Przypisano | 356x50 | base | -
  - 134:122877 | TOAST · Zapisano pojazd | 356x50 | base | -
  - 134:122887 | TOAST · Zapisano typ | 356x50 | base | -
  - 134:122897 | TOAST · Wysłano zaproszenie | 356x50 | base | -
  - 134:122907 | TOAST · Zapisano bazę | 356x50 | base | -
  - 134:122917 | TOAST · Wysłano przypomnienie | 356x50 | base | -
  - 134:122927 | TOAST · Powiadomiono kupującego | 356x50 | base | -

_Counts: {'sections': 20, 'frames': 72, 'base': 18, 'dark': 5, 'state': 23, 'overlay': 13, 'tablet': 5, 'toast': 10}; distinct IDs: 29_

## Page 1:10 05 Kierowca (mobile)

### SCR-501 Mój kurs dziś  (section 41:4673)
  - [text] 41:4674 'caption · SCR-501'
  - 91:31691 | SCR-501 Mój kurs dziś | 390x844 | base | mobile
  - 91:31800 | DLG-501 Rozpocznij kurs | 390x844 | base | mobile | OVERLAY CLONE: base screen + Scrim + Drawer 390x416
  - 124:17520 | SCR-501 · Dark | 390x844 | dark | mobile
  - 132:55208 | SCR-501 · Stan E1 | 390x844 | state E1 | mobile
  - 132:55375 | SCR-501 · Stan S1 | 390x844 | state S1 | mobile
  - 132:55497 | SCR-501 · Stan X1 | 390x844 | state X1 | mobile
### SCR-502 Odbiór u sprzedawcy  (section 41:4877)
  - [text] 41:4878 'caption · SCR-502'
  - 42:7858 | SCR-502 Odbiór u sprzedawcy | 390x844 | base | mobile
  - 91:32083 | DLG-503 Plomba | 390x844 | base | mobile | OVERLAY CLONE: base screen + Scrim + Drawer 390x410
  - 108:1572 | DLG-502 Odbiór częściowy | 390x844 | base | mobile | OVERLAY CLONE: base screen + Scrim + Drawer 390x611
  - 124:17549 | SCR-502 · Dark | 390x844 | dark | mobile
  - 132:55619 | SCR-502 · Stan X1 | 390x844 | state X1 | mobile
  - 132:55790 | SCR-502 · Stan S1 | 390x844 | state S1 | mobile
### SCR-504 Dostawa do odbiorcy  (section 41:5017)
  - [text] 41:5018 'caption · SCR-504'
  - 42:8018 | SCR-504 Dostawa do odbiorcy | 390x844 | base | mobile
  - 95:5957 | DLG-506 Nie można doręczyć | 390x844 | base | mobile | OVERLAY CLONE: base screen + Scrim + Drawer 390x786
  - 107:1433 | DLG-505 Plomba się nie zgadza | 390x844 | base | mobile | OVERLAY CLONE: base screen + Scrim + Drawer 390x616
  - 124:17605 | SCR-504 · Dark | 390x844 | dark | mobile
### SCR-505 Potwierdzenie doręczenia  (section 41:5118)
  - [text] 41:5119 'caption · SCR-505'
  - 42:8156 | SCR-505 Potwierdzenie doręczenia | 390x844 | base | mobile
  - 91:32288 | DLG-504 Brak lub uszkodzenie | 390x844 | base | mobile | OVERLAY CLONE: base screen + Scrim + Drawer 390x588
  - 124:20060 | SCR-505 · Dark | 390x844 | dark | mobile
  - 132:56160 | SCR-505 · Stan X1 | 390x844 | state X1 | mobile
  - 132:56238 | SCR-505 · Stan S1 | 390x844 | state S1 | mobile
### SCR-503 Skaner HU  (section 91:32081)
  - [text] 91:32082 'caption · SCR-503'
  - 91:31980 | SCR-503 Skaner HU | 390x844 | base | mobile
  - 124:17567 | SCR-503 · Dark | 390x844 | dark | mobile
  - 132:55925 | SCR-503 · Stan X1 | 390x844 | state X1 | mobile
  - 132:56006 | SCR-503 · Stan X2 | 390x844 | state X2 | mobile
  - 132:56083 | SCR-503 · Stan X3 | 390x844 | state X3 | mobile
### SCR-506 Mapa trasy  (section 91:32521)
  - [text] 91:32522 'caption · SCR-506'
  - 91:32444 | SCR-506 Mapa trasy | 390x844 | base | mobile
  - 124:20071 | SCR-506 · Dark | 390x844 | dark | mobile
  - 132:56316 | SCR-506 · Stan X1 | 390x844 | state X1 | mobile
### SCR-507 Zakończ kurs  (section 91:32599)
  - [text] 91:32600 'caption · SCR-507'
  - 91:32523 | SCR-507 Zakończ kurs | 390x844 | base | mobile
  - 124:20089 | SCR-507 · Dark | 390x844 | dark | mobile
  - 132:56406 | SCR-507 · Stan X1 | 390x844 | state X1 | mobile
### SCR-508 Dokumenty kursu  (section 107:1768)
  - [text] 107:1769 'caption · SCR-508'
  - 107:1637 | SCR-508 Dokumenty kursu | 390x844 | base | mobile
  - 124:20119 | SCR-508 · Dark | 390x844 | dark | mobile
### Toasts · prototyp  (section 134:125969)
  - 134:125970 | TOAST · Zapisano odbiór częściowy | 356x50 | base | -
  - 134:125980 | TOAST · Zapisano plombę | 356x50 | base | -
  - 134:125990 | TOAST · Dodano do PoD | 356x50 | base | -
  - 134:126000 | TOAST · Zgłoszono niezgodność plomby | 356x50 | base | -
  - 134:126010 | TOAST · Otwieranie podglądu wydruku… | 356x50 | base | -

_Counts: {'sections': 9, 'frames': 39, 'base': 8, 'dark': 8, 'state': 12, 'overlay': 6, 'toast': 5}; distinct IDs: 14_

## Page 1:11 06 Finanse i ryzyko

### SCR-605 Kolejka weryfikacji ryzyka  (section 95:3863)
  - [text] 95:3864 'caption · SCR-605'
  - 95:3461 | SCR-605 Kolejka weryfikacji ryzyka | 1440x900 | base | sidebar-shell
  - 124:20219 | SCR-605 · Dark | 1440x900 | dark | sidebar-shell
  - 127:23153 | SCR-605 · Tablet | 1024x900 | tablet | sidebar-shell
  - 132:57167 | SCR-605 · Stan E1 | 1440x900 | state E1 | sidebar-shell
### SCR-606 Weryfikacja zamówienia  (section 95:4216)
  - [text] 95:4217 'caption · SCR-606'
  - 95:3865 | SCR-606 Weryfikacja zamówienia | 1440x900 | base | sidebar-shell
  - 95:4218 | DLG-603 Zatwierdź zamówienie | 1440x900 | base | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Dialog 560x422
  - 95:4575 | DLG-604 Odrzuć zamówienie | 1440x900 | base | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Dialog 560x438
  - 124:20272 | SCR-606 · Dark | 1440x900 | dark | sidebar-shell
  - 127:23542 | SCR-606 · Tablet | 1024x900 | tablet | sidebar-shell
  - 132:57360 | SCR-606 · Stan S1 | 1440x900 | state S1 | sidebar-shell
  - 132:57590 | SCR-606 · Stan S2 | 1440x900 | state S2 | sidebar-shell
### SCR-601 Finanse platformy  (section 109:1459)
  - [text] 109:1460 'caption · SCR-601'
  - 109:1107 | SCR-601 Finanse platformy | 1440x900 | base | sidebar-shell
  - 124:20165 | SCR-601 · Dark | 1440x900 | dark | sidebar-shell
  - 127:22676 | SCR-601 · Tablet | 1024x900 | tablet | sidebar-shell
  - 132:56478 | SCR-601 · Stan E1 | 1440x900 | state E1 | sidebar-shell
### SCR-602 Naliczenia prowizji  (section 109:1905)
  - [text] 109:1906 'caption · SCR-602'
  - 109:1461 | SCR-602 Naliczenia prowizji | 1440x900 | base | sidebar-shell
  - 132:56726 | SCR-602 · Stan E1 | 1440x900 | state E1 | sidebar-shell
### SCR-603 Stawki prowizji  (section 109:2241)
  - [text] 109:2242 'caption · SCR-603'
  - 109:1907 | SCR-603 Stawki prowizji | 1440x900 | base | sidebar-shell
  - 109:2243 | DLG-601 Stawka prowizji | 1440x900 | base | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Dialog 560x488
### SCR-604 Płatności przelewem  (section 109:2944)
  - [text] 109:2945 'caption · SCR-604'
  - 109:2617 | SCR-604 Płatności przelewem | 1440x900 | base | sidebar-shell
  - 132:56979 | SCR-604 · Stan E1 | 1440x900 | state E1 | sidebar-shell
### SCR-607 Oceny ryzyka firm  (section 109:3366)
  - [text] 109:3367 'caption · SCR-607'
  - 109:2946 | SCR-607 Oceny ryzyka firm | 1440x900 | base | sidebar-shell
### SCR-608 Zwroty ręczne  (section 109:3650)
  - [text] 109:3651 'caption · SCR-608'
  - 109:3368 | SCR-608 Zwroty ręczne | 1440x900 | base | sidebar-shell
  - 132:57820 | SCR-608 · Stan E1 | 1440x900 | state E1 | sidebar-shell
### Toasts · prototyp  (section 134:131177)
  - 134:131178 | TOAST · Pobieranie: Eksport CSV | 356x50 | base | -
  - 134:131189 | TOAST · Zapisano stawkę | 356x50 | base | -

_Counts: {'sections': 9, 'frames': 26, 'base': 8, 'dark': 3, 'state': 7, 'overlay': 3, 'tablet': 3, 'toast': 2}; distinct IDs: 11_

## Page 1:12 07 Platforma (Admin)

### SCR-711 Weryfikacja firm (KYB)  (section 41:736)
  - [text] 41:737 'caption · SCR-711'
  - 43:1244 | SCR-711 Weryfikacja firm (KYB) | 1440x900 | base | sidebar-shell
  - 124:20506 | SCR-711 · Dark | 1440x900 | dark | sidebar-shell
  - 127:24790 | SCR-711 · Tablet | 1024x900 | tablet | sidebar-shell
  - 132:59710 | SCR-711 · Stan E1 | 1440x900 | state E1 | sidebar-shell
### SCR-712 Wniosek KYB  (section 41:1192)
  - [text] 41:1193 'caption · SCR-712'
  - 43:1782 | SCR-712 Wniosek KYB | 1440x1008 | base | sidebar-shell
  - 43:2196 | DLG-712 Zatwierdź firmę | 1440x1008 | base | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Dialog 560x446
  - 64:4938 | DLG-711 Poproś o uzupełnienie | 1440x1008 | base | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Dialog 560x482
  - 111:6003 | DLG-713 Odrzuć wniosek | 1440x1008 | base | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Dialog 560x422
  - 124:22503 | SCR-712 · Dark | 1440x1008 | dark | sidebar-shell
  - 127:25309 | SCR-712 · Tablet | 1024x1008 | tablet | sidebar-shell
  - 132:59968 | SCR-712 · Stan X1 | 1440x1008 | state X1 | sidebar-shell
  - 132:60165 | SCR-712 · Stan X2 | 1440x1008 | state X2 | sidebar-shell
  - 132:60362 | SCR-712 · Stan S1 | 1440x1008 | state S1 | sidebar-shell
  - 132:60559 | DLG-712 · Stan X1 | 1440x1008 | state X1 | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Dialog 560x530
### SCR-701 Moderacja katalogu  (section 60:1772)
  - [text] 60:1773 'caption · SCR-701'
  - 60:1244 | SCR-701 Moderacja katalogu | 1440x900 | base | sidebar-shell
  - 124:20361 | SCR-701 · Dark | 1440x900 | dark | sidebar-shell
  - 127:23931 | SCR-701 · Tablet | 1024x900 | tablet | sidebar-shell
  - 132:58578 | SCR-701 · Stan E1 | 1440x900 | state E1 | sidebar-shell
### SCR-702 Zgłoszenie — przegląd  (section 60:2139)
  - [text] 60:2140 'caption · SCR-702'
  - 60:1774 | SCR-702 Zgłoszenie — przegląd | 1440x900 | base | sidebar-shell
  - 60:2141 | DLG-701 Zatwierdź produkt | 1440x900 | base | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Dialog 560x480
  - 60:2494 | DLG-702 Połącz z produktem | 1440x900 | base | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Dialog 560x426
  - 110:6978 | DLG-703 Odrzuć zgłoszenie | 1440x900 | base | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Dialog 560x406
  - 124:20420 | SCR-702 · Dark | 1440x900 | dark | sidebar-shell
  - 127:24424 | SCR-702 · Tablet | 1024x900 | tablet | sidebar-shell
  - 132:58820 | SCR-702 · Stan S1 | 1440x900 | state S1 | sidebar-shell
  - 132:59047 | DLG-702 · Stan X1 | 1440x900 | state X1 | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Dialog 560x406
### SCR-724 Spór — rozstrzygnięcie  (section 95:3059)
  - [text] 95:3060 'caption · SCR-724'
  - 95:2766 | SCR-724 Spór — rozstrzygnięcie | 1440x900 | base | sidebar-shell
  - 95:3061 | DLG-721 Rozstrzygnięcie sporu | 1440x900 | base | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Dialog 560x610
  - 132:61642 | SCR-724 · Stan S1 | 1440x900 | state S1 | sidebar-shell
  - 132:61876 | SCR-724 · Stan S2 | 1440x900 | state S2 | sidebar-shell
  - 132:62110 | SCR-724 · Stan S3 | 1440x900 | state S3 | sidebar-shell
  - 132:62343 | DLG-721 · Stan X1 | 1440x900 | state X1 | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Dialog 560x590
### SCR-723 Spory  (section 95:7494)
  - [text] 95:7495 'caption · SCR-723'
  - 95:7086 | SCR-723 Spory | 1440x900 | base | sidebar-shell
  - 132:61401 | SCR-723 · Stan E1 | 1440x900 | state E1 | sidebar-shell
### SCR-700 Pulpit platformy  (section 103:13640)
  - [text] 103:13641 'caption · SCR-700'
  - 103:13282 | SCR-700 Pulpit platformy | 1440x936 | base | sidebar-shell
  - 132:58387 | SCR-700 · Stan S1 | 1440x936 | state S1 | sidebar-shell
### SCR-726 Analityka platformy  (section 103:14076)
  - [text] 103:14077 'caption · SCR-726'
  - 103:13642 | SCR-726 Analityka platformy | 1440x1000 | base | sidebar-shell
  - 124:22568 | SCR-726 · Dark | 1440x1000 | dark | sidebar-shell
  - 127:25801 | SCR-726 · Tablet | 1024x1000 | tablet | sidebar-shell
  - 132:62822 | SCR-726 · Stan S1 | 1440x1000 | state S1 | sidebar-shell
### SCR-731 Role platformy  (section 103:14369)
  - [text] 103:14370 'caption · SCR-731'
  - 103:14078 | SCR-731 Role platformy | 1440x900 | base | sidebar-shell
  - 103:14371 | DLG-732 Role pracownika | 1440x900 | base | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Dialog 560x442
  - 111:7927 | DLG-731 Zaproś pracownika platformy | 1440x900 | base | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Dialog 560x542
  - 132:63016 | DLG-731 · Stan X1 | 1440x900 | state X1 | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Dialog 560x542
  - 132:63203 | DLG-732 · Stan X1 | 1440x900 | state X1 | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Dialog 560x422
### SCR-703 Duplikaty  (section 110:4981)
  - [text] 110:4982 'caption · SCR-703'
  - 110:7317 | SCR-703 Duplikaty | 1440x900 | base | sidebar-shell
  - 132:59265 | SCR-703 · Stan E1 | 1440x900 | state E1 | sidebar-shell
### SCR-704 Scalanie produktów  (section 110:5300)
  - [text] 110:5301 'caption · SCR-704'
  - 110:7657 | SCR-704 Scalanie produktów | 1440x900 | base | sidebar-shell
  - 110:7967 | DLG-704 Potwierdź scalenie | 1440x900 | base | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Dialog 560x382
  - 132:59497 | DLG-704 · Stan X1 | 1440x900 | state X1 | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Dialog 560x362
### SCR-705 Atrybuty kategorii  (section 110:5975)
  - [text] 110:5976 'caption · SCR-705'
  - 110:8295 | SCR-705 Atrybuty kategorii | 1440x900 | base | sidebar-shell
  - 110:8644 | DLG-705 Atrybut | 1440x900 | base | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Dialog 560x516
### SCR-706 Produkty katalogu  (section 110:6703)
  - [text] 110:6704 'caption · SCR-706'
  - 110:9020 | SCR-706 Produkty katalogu | 1440x900 | base | sidebar-shell
### SCR-707 Produkt — edycja  (section 110:6976)
  - [text] 110:6977 'caption · SCR-707'
  - 110:9375 | SCR-707 Produkt — edycja | 1440x900 | base | sidebar-shell
### SCR-721 Firmy  (section 111:7262)
  - [text] 111:7263 'caption · SCR-721'
  - 111:6876 | SCR-721 Firmy | 1440x900 | base | sidebar-shell
  - 132:60753 | SCR-721 · Stan E1 | 1440x900 | state E1 | sidebar-shell
### SCR-722 Firma — szczegóły  (section 111:7616)
  - [text] 111:7617 'caption · SCR-722'
  - 111:7264 | SCR-722 Firma — szczegóły | 1440x900 | base | sidebar-shell
  - 112:7714 | DLG-714 Zablokuj firmę | 1440x900 | base | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Dialog 560x458
  - 132:60999 | SCR-722 · Stan S1 | 1440x900 | state S1 | sidebar-shell
  - 132:61200 | SCR-722 · Stan S2 | 1440x900 | state S2 | sidebar-shell
### SCR-725 Dziennik audytu  (section 111:7925)
  - [text] 111:7926 'caption · SCR-725'
  - 111:7618 | SCR-725 Dziennik audytu | 1440x900 | base | sidebar-shell
  - 132:62582 | SCR-725 · Stan E1 | 1440x900 | state E1 | sidebar-shell
### SCR-732 Ustawienia platformy  (section 111:8486)
  - [text] 111:8487 'caption · SCR-732'
  - 111:8268 | SCR-732 Ustawienia platformy | 1440x900 | base | sidebar-shell
### Toasts · prototyp  (section 134:146723)
  - 134:146724 | TOAST · Zapisano atrybut | 356x50 | base | -
  - 134:146734 | TOAST · Zapisano produkt | 356x50 | base | -
  - 134:146744 | TOAST · Ponowiono sprawdzenie | 356x50 | base | -
  - 134:146754 | TOAST · Firma zablokowana | 356x50 | base | -
  - 134:146764 | TOAST · Pobieranie: Eksport CSV | 356x50 | base | -
  - 134:146775 | TOAST · Wysłano zaproszenie | 356x50 | base | -
  - 134:146785 | TOAST · Zapisano role | 356x50 | base | -

_Counts: {'sections': 19, 'frames': 70, 'base': 18, 'dark': 5, 'state': 23, 'overlay': 18, 'tablet': 5, 'toast': 7}; distinct IDs: 30_

## Page 1:13 08 Firma (Company)

### SCR-801 Pierwsze kroki  (section 63:436)
  - [text] 63:437 'caption · SCR-801'
  - 63:28 | SCR-801 Pierwsze kroki | 1440x968 | base | sidebar-shell
  - 124:22631 | SCR-801 · Dark | 1440x968 | dark | sidebar-shell
  - 127:26262 | SCR-801 · Tablet | 1024x968 | tablet | sidebar-shell
  - 132:63380 | SCR-801 · Stan S1 | 1440x968 | state S1 | sidebar-shell
  - 132:63656 | SCR-801 · Stan S2 | 1440x968 | state S2 | sidebar-shell
### SCR-802 Profil firmy  (section 63:718)
  - [text] 63:719 'caption · SCR-802'
  - 63:438 | SCR-802 Profil firmy | 1440x900 | base | sidebar-shell
  - 63:720 | DLG-801 Zmień rachunek bankowy | 1440x900 | base | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Dialog 560x440
  - 124:22705 | SCR-802 · Dark | 1440x900 | dark | sidebar-shell
  - 127:26714 | SCR-802 · Tablet | 1024x900 | tablet | sidebar-shell
  - 132:63874 | SCR-802 · Stan X1 | 1440x900 | state X1 | sidebar-shell
  - 132:64095 | SCR-802 · Stan X2 | 1440x900 | state X2 | sidebar-shell
  - 132:66833 | DLG-801 · Stan X1 | 1440x900 | state X1 | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Dialog 560x420
### SCR-803 Weryfikacja firmy  (section 63:1452)
  - [text] 63:1453 'caption · SCR-803'
  - 64:1616 | SCR-803 Weryfikacja firmy | 1440x900 | base | sidebar-shell
  - 64:1999 | DLG-802 Dodaj dokument | 1440x900 | base | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Dialog 560x344
  - 64:2400 | DLG-803 Wyślij do weryfikacji | 1440x900 | base | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Dialog 560x362
  - 124:22791 | SCR-803 · Dark | 1440x900 | dark | sidebar-shell
  - 127:27055 | SCR-803 · Tablet | 1024x900 | tablet | sidebar-shell
  - 132:67052 | SCR-803 · Stan S1 | 1440x900 | state S1 | sidebar-shell
  - 132:67245 | SCR-803 · Stan S2 | 1440x900 | state S2 | sidebar-shell
  - 132:67438 | SCR-803 · Stan S3 | 1440x900 | state S3 | sidebar-shell
  - 132:67630 | SCR-803 · Stan S4 | 1440x900 | state S4 | sidebar-shell
  - 132:67823 | SCR-803 · Stan S5 | 1440x900 | state S5 | sidebar-shell
  - 132:68016 | SCR-803 · Stan S6 | 1440x900 | state S6 | sidebar-shell
  - 132:68209 | DLG-802 · Stan X1 | 1440x900 | state X1 | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Dialog 560x428
  - 132:68407 | DLG-802 · Stan X2 | 1440x900 | state X2 | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Dialog 560x428
### SCR-806 Integracje  (section 97:2011)
  - [text] 97:2012 'caption · SCR-806'
  - 97:1616 | SCR-806 Integracje | 1440x900 | base | sidebar-shell
  - 97:2013 | DLG-808 Nowe połączenie | 1440x900 | base | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Dialog 560x484
  - 97:2415 | DLG-809 Klucz API | 1440x900 | base | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Dialog 560x384
  - 98:4900 | DLG-810 Import pliku | 1440x900 | base | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Dialog 560x466
  - 132:69734 | SCR-806 · Stan E1 | 1440x900 | state E1 | sidebar-shell
  - 132:69972 | DLG-810 · Stan X1 | 1440x900 | state X1 | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Dialog 560x550
### SCR-808 Mapowanie pól  (section 97:3804)
  - [text] 97:3805 'caption · SCR-808'
  - 97:3510 | SCR-808 Mapowanie pól | 1440x900 | base | sidebar-shell
### SCR-809 Raport importu  (section 97:4253)
  - [text] 97:4254 'caption · SCR-809'
  - 97:3806 | SCR-809 Raport importu | 1440x1056 | base | sidebar-shell
  - 97:4255 | DLG-811 Błąd wiersza | 1440x1056 | base | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Dialog 560x430
  - 124:22948 | SCR-809 · Dark | 1440x1056 | dark | sidebar-shell
  - 127:28206 | SCR-809 · Tablet | 1024x1056 | tablet | sidebar-shell
  - 132:70208 | SCR-809 · Stan L1 | 1440x1056 | state L1 | sidebar-shell
  - 132:70492 | SCR-809 · Stan S1 | 1440x1056 | state S1 | sidebar-shell
  - 132:70738 | SCR-809 · Stan X1 | 1440x1056 | state X1 | sidebar-shell
  - 132:70984 | SCR-809 · Stan X2 | 1440x1056 | state X2 | sidebar-shell
### SCR-810 Webhooki  (section 97:5023)
  - [text] 97:5024 'caption · SCR-810'
  - 97:4686 | SCR-810 Webhooki | 1440x900 | base | sidebar-shell
  - 97:5025 | DLG-812 Webhook | 1440x900 | base | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Dialog 560x546
  - 97:5384 | DLG-813 Test webhooka | 1440x900 | base | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Dialog 560x418
  - 113:6248 | DLG-814 Sekret HMAC | 1440x900 | base | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Dialog 560x508
  - 132:71230 | SCR-810 · Stan E1 | 1440x900 | state E1 | sidebar-shell
  - 132:71420 | DLG-812 · Stan X1 | 1440x900 | state X1 | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Dialog 560x526
  - 132:71607 | DLG-813 · Stan S1 | 1440x900 | state S1 | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Dialog 560x418
  - 132:71782 | DLG-813 · Stan X1 | 1440x900 | state X1 | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Dialog 560x418
### SCR-811 Log dostaw webhooków  (section 97:6153)
  - [text] 97:6154 'caption · SCR-811'
  - 97:5725 | SCR-811 Log dostaw webhooków | 1440x900 | base | sidebar-shell
  - 132:71958 | SCR-811 · Stan E1 | 1440x900 | state E1 | sidebar-shell
### SCR-812 Eksporty  (section 97:6467)
  - [text] 97:6468 'caption · SCR-812'
  - 97:6155 | SCR-812 Eksporty | 1440x900 | base | sidebar-shell
  - 132:72207 | SCR-812 · Stan E1 | 1440x900 | state E1 | sidebar-shell
### SCR-807 Połączenie — szczegóły  (section 97:6816)
  - [text] 97:6817 'caption · SCR-807'
  - 97:6469 | SCR-807 Połączenie — szczegóły | 1440x900 | base | sidebar-shell
### SCR-804 Pracownicy  (section 103:19704)
  - [text] 103:19705 'caption · SCR-804'
  - 103:19412 | SCR-804 Pracownicy | 1440x900 | base | sidebar-shell
  - 103:19706 | DLG-804 Zaproś pracownika | 1440x900 | base | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Dialog 560x566
  - 103:20034 | DLG-805 Role pracownika | 1440x900 | base | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Dialog 560x370
  - 114:6604 | DLG-806 Dezaktywuj pracownika | 1440x900 | base | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Dialog 560x318
  - 124:22849 | SCR-804 · Dark | 1440x900 | dark | sidebar-shell
  - 127:27483 | SCR-804 · Tablet | 1024x900 | tablet | sidebar-shell
  - 132:68598 | SCR-804 · Stan E1 | 1440x900 | state E1 | sidebar-shell
  - 132:68788 | DLG-804 · Stan X1 | 1440x900 | state X1 | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Dialog 560x546
  - 132:68977 | DLG-805 · Stan X1 | 1440x900 | state X1 | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Dialog 560x350
  - 132:69154 | DLG-806 · Stan X1 | 1440x900 | state X1 | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Dialog 560x402
### SCR-805 Lokalizacje  (section 113:6246)
  - [text] 113:6247 'caption · SCR-805'
  - 113:5851 | SCR-805 Lokalizacje | 1440x900 | base | sidebar-shell
  - 113:6597 | DLG-807 Adres dostawy | 1440x900 | base | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Dialog 720x514
  - 124:22896 | SCR-805 · Dark | 1440x900 | dark | sidebar-shell
  - 127:27812 | SCR-805 · Tablet | 1024x900 | tablet | sidebar-shell
  - 132:69324 | SCR-805 · Stan E1 | 1440x900 | state E1 | sidebar-shell
  - 132:69528 | DLG-807 · Stan X1 | 1440x900 | state X1 | sidebar-shell | OVERLAY CLONE: base screen + Scrim + Dialog 720x598
### Toasts · prototyp  (section 134:163233)
  - 134:163234 | TOAST · Zapisano dane firmy | 356x50 | base | -
  - 134:163244 | TOAST · Rachunek zapisany — sprawdzamy w Białej liście | 356x70 | base | -
  - 134:163254 | TOAST · Przesłano dokument | 356x50 | base | -
  - 134:163264 | TOAST · Wniosek wysłany | 356x50 | base | -
  - 134:163274 | TOAST · Wysłano zaproszenie | 356x50 | base | -
  - 134:163284 | TOAST · Zapisano role | 356x50 | base | -
  - 134:163294 | TOAST · Pracownik dezaktywowany | 356x50 | base | -
  - 134:163304 | TOAST · Zapisano adres | 356x50 | base | -
  - 134:163314 | TOAST · Skopiowano klucz | 356x50 | base | -
  - 134:163324 | TOAST · Zapisano mapowanie | 356x50 | base | -
  - 134:163334 | TOAST · Pobieranie: Pobierz błędy (CSV) | 356x50 | base | -
  - 134:163345 | TOAST · Zapisano webhook | 356x50 | base | -
  - 134:163355 | TOAST · Skopiowano | 356x50 | base | -
  - 134:163365 | TOAST · Ponowiono dostawę | 356x50 | base | -
  - 134:163375 | TOAST · Eksport gotowy | 356x50 | base | -
  - 134:163385 | TOAST · Pobieranie: Pobierz | 356x50 | base | -

_Counts: {'sections': 13, 'frames': 85, 'base': 12, 'dark': 6, 'state': 31, 'overlay': 25, 'tablet': 6, 'toast': 16}; distinct IDs: 26_

## Page 1:14 Flows

15 sections `PF-01…PF-15 · diagram`, each containing one `Flow · PF-xx` frame: title text, a subtitle '<N> kroków · role: …', a legend line (→ click within same role · ⇢ event/hand-off to another role · ▶ …), then numbered `edge N` rows: `step · <SCR/DLG-id>` card → connector label frame → `step · <id>` card. It is a static flow diagram (no screen clones).

- **PF-01 Złota ścieżka zamówienia** section `136:31` / frame `136:32` — 26 edges: SCR-711 → SCR-712 → DLG-712 → SCR-711 → SCR-102 → DLG-101 → SCR-104 → SCR-105 → DLG-102 → SCR-105 → SCR-106 → DLG-108 → SCR-111 → SCR-112 → SCR-108 → SCR-316 → SCR-317 → DLG-314 → SCR-402 → SCR-403 → DLG-403 → SCR-501 → SCR-502 → SCR-501 → SCR-504 → SCR-505 → SCR-108 → DLG-105
- **PF-02 Zapytanie ofertowe z katalogu** section `136:426` / frame `136:427` — 23 edges: SCR-113 → SCR-114 → SCR-115 → DLG-110 → SCR-115 → DLG-111 → SCR-115 → SCR-116 → SCR-117 → SCR-118 → SCR-217 → SCR-218 → SCR-219 → DLG-212 → SCR-219 → SCR-220 → SCR-118 → SCR-119 → DRW-103 → SCR-119 → DLG-115 → SCR-221 → SCR-220 → SCR-119 → SCR-120 → DLG-117 → SCR-121 → SCR-108
- **PF-03 Nowy produkt i moderacja katalogu** section `136:776` / frame `136:777` — 15 edges: SCR-202 → SCR-206 → SCR-208 → DRW-201 → SCR-208 → SCR-209 → SCR-210 → SCR-211 → SCR-212 → SCR-701 → SCR-702 → DLG-702 → SCR-702 → DLG-701 → SCR-701 → SCR-212 → SCR-206 → SCR-207 → SCR-209
- **PF-04 Rejestracja firmy i KYB** section `137:28` / frame `137:29` — 16 edges: SCR-001 → SCR-005 → SCR-006 → SCR-002 → SCR-801 → SCR-802 → DLG-801 → SCR-801 → SCR-803 → DLG-802 → SCR-803 → DLG-803 → SCR-711 → SCR-712 → DLG-711 → SCR-712 → DLG-712 → SCR-801 → SCR-805 → DLG-807
- **PF-05 Magazyn: PZ, FEFO, WZ, ślad partii** section `137:273` / frame `137:274` — 14 edges: SCR-306 → SCR-307 → DLG-305 → SCR-307 → DLG-306 → SCR-307 → DLG-307 → SCR-310 → SCR-304 → SCR-310 → SCR-304 → SCR-214 → SCR-317 → DLG-313 → SCR-317 → DLG-314 → SCR-214 → SCR-223 → SCR-304 → SCR-306 → SCR-309
- **PF-06 Logistyka: planowanie, rampy, załadunek, kierowca** section `137:488` / frame `137:489` — 22 edges: SCR-402 → DLG-401 → SCR-402 → SCR-403 → DRW-401 → DLG-405 → DRW-401 → DLG-404 → SCR-403 → DLG-403 → SCR-318 → SCR-319 → DLG-207 → SCR-319 → DLG-316 → SCR-501 → DLG-501 → SCR-502 → SCR-503 → SCR-502 → DLG-503 → SCR-504 → SCR-505 → DLG-504 → SCR-501 → SCR-506 → SCR-505 → SCR-507 → SCR-406 → DLG-107 → SCR-406 → SCR-416 → SCR-401 → SCR-403
- **PF-07 Faktury i płatności** section `137:823` / frame `137:824` — 9 edges: SCR-109 → SCR-110 → DLG-010 → SCR-110 → DLG-108 → SCR-111 → SCR-112 → SCR-108 → SCR-110 → DLG-109 → SCR-109 → SCR-226 → DLG-214
- **PF-08 Niedoręczenie, spór i korekta** section `137:963` / frame `137:964` — 13 edges: SCR-504 → DLG-506 → SCR-505 → DLG-504 → SCR-108 → DLG-106 → SCR-123 → SCR-214 → DLG-209 → SCR-723 → SCR-724 → DLG-107 → SCR-724 → DLG-721 → SCR-123 → DLG-010
- **PF-09 Ryzyko: poziom D i ręczna weryfikacja** section `137:1163` / frame `137:1164` — 7 edges: SCR-105 → SCR-106 → SCR-605 → SCR-606 → DLG-603 → SCR-606 → DLG-604 → DLG-603 → SCR-605 → DLG-603 → SCR-108
- **PF-10 Integracje: import, webhooki, eksporty** section `137:1273` / frame `137:1274` — 12 edges: SCR-806 → DLG-808 → DLG-809 → SCR-807 → SCR-808 → SCR-807 → DLG-810 → SCR-809 → DLG-811 → SCR-806 → SCR-810 → DLG-812 → SCR-810 → DLG-813 → SCR-810 → SCR-811 → SCR-806 → SCR-812
- **PF-11 Inwentaryzacja i przesunięcia** section `137:1458` / frame `137:1459` — 10 edges: SCR-311 → DLG-308 → SCR-312 → DLG-309 → SCR-313 → SCR-315 → DLG-311 → SCR-314 → SCR-315 → DRW-301 → SCR-314 → SCR-414 → SCR-313 → DLG-310 → SCR-302 → DLG-302
- **PF-12 Analityka i ocena sprzedawcy** section `137:1613` / frame `137:1614` — 7 edges: SCR-201 → SCR-222 → SCR-223 → SCR-201 → SCR-227 → SCR-224 → SCR-203 → SCR-101 → SCR-109 → SCR-700 → SCR-726 → SCR-401 → SCR-403
- **PF-13 Role i dostęp** section `137:1723` / frame `137:1724` — 10 edges: SCR-804 → DLG-804 → SCR-008 → SCR-004 → SCR-007 → SCR-101 → SCR-009 → SCR-007 → SCR-009 → SCR-010 → SCR-804 → DLG-805 → SCR-731 → DLG-732 → SCR-700 → SCR-711
- **PF-14 Ceny i ochrona marży** section `137:1878` / frame `137:1879` — 9 edges: SCR-202 → SCR-203 → DLG-201 → SCR-203 → DLG-202 → SCR-204 → DLG-204 → SCR-204 → SCR-205 → DLG-205 → SCR-204 → SCR-215 → DLG-210 → SCR-215 → SCR-103
- **PF-15 Powiadomienia** section `137:2018` / frame `137:2019` — 4 edges: SCR-009 → DRW-001 → SCR-014 → SCR-015 → SCR-009 → SCR-015

## Page 1:15 Prototype

15 sections (one per flow PF-01…PF-15). Each holds full-size clickable screen clones named `PF-xx · NN · <SCR/DLG/DRW-id> <name>` (1440-wide desktop or 390x844 mobile), laid out horizontally. Overlay steps are clones with Scrim + Dialog/Sheet/AlertDialog/Drawer. Hand-off hotspot buttons are instances named `[H:PF-xx] Dalej jako: <role> · <Event> →`, `[H:PF-xx] Dalej: następny krok →`, or `[H:PF-xx] ↺ Koniec scenariusza — od początku` (restart).

- **PF-15 Powiadomienia** `135:1078` (4 frames): 01:SCR-009`135:1079`, 02:DRW-001`135:1264`, 03:SCR-014`135:1523`, 04:SCR-015`135:1750`
  - hand-off hotspots: [H:PF-15] Powiadomienia → | [H:PF-15] ↺ ↺ Koniec scenariusza — od początku
- **PF-01 Złota ścieżka zamówienia** `135:1982` (24 frames): 01:SCR-711`135:1983`, 02:SCR-712`135:2545`, 03:DLG-712`135:2957`, 04:SCR-102`135:3395`, 05:DLG-101`135:3882`, 06:SCR-104`135:4409`, 07:SCR-105`135:4736`, 08:DLG-102`135:5104`, 09:SCR-106`135:5502`, 10:DLG-108`135:5820`, 11:SCR-111`135:6254`, 12:SCR-112`135:6332`, 13:SCR-108`135:6528`, 14:SCR-316`135:6943`, 15:SCR-317`135:7379`, 16:DLG-314`135:7766`, 17:SCR-402`135:8188`, 18:SCR-403`135:8675`, 19:DLG-403`135:9072`, 20:SCR-501`135:9493`, 21:SCR-502`135:9642`, 22:SCR-504`135:9822`, 23:SCR-505`135:9948`, 24:DLG-105`135:10028`
  - hand-off hotspots: [H:PF-01] Dalej jako: kierowca → | [H:PF-01] Dalej jako: kupujący · ShipmentDelivered → | [H:PF-01] Dalej jako: kupujący → | [H:PF-01] Dalej jako: magazynier · OrderPaid → | [H:PF-01] Dalej jako: planista · ShipmentReady → | [H:PF-01] Dalej: następny krok → | [H:PF-01] ↺ ↺ Koniec scenariusza — od początku
- **PF-02 Zapytanie ofertowe z katalogu** `135:10508` (21 frames): 01:SCR-113`135:10509`, 02:SCR-114`135:10948`, 03:SCR-115`135:11340`, 04:DLG-110`135:11703`, 05:DLG-111`135:12163`, 06:SCR-116`135:12609`, 07:SCR-117`135:13053`, 08:SCR-118`135:13373`, 09:SCR-217`135:13805`, 10:SCR-218`135:14269`, 11:SCR-219`135:14558`, 12:DLG-212`135:14884`, 13:SCR-220`135:15298`, 14:SCR-119`135:15619`, 15:DRW-103`135:16066`, 16:DLG-115`135:16598`, 17:SCR-221`135:17112`, 18:SCR-120`135:17366`, 19:DLG-117`135:17674`, 20:SCR-121`135:18028`, 21:SCR-108`135:18311`
  - hand-off hotspots: [H:PF-02] Dalej jako: kupujący → | [H:PF-02] Dalej jako: sprzedawca · CounterOffered → | [H:PF-02] Dalej jako: sprzedawca · RfqPublished → | [H:PF-02] Szczegóły oferty → | [H:PF-02] ↺ ↺ Koniec scenariusza — od początku
- **PF-03 Nowy produkt i moderacja katalogu** `135:18740` (13 frames): 01:SCR-202`135:18741`, 02:SCR-206`135:19212`, 03:SCR-208`135:19460`, 04:DRW-201`135:19813`, 05:SCR-209`135:20251`, 06:SCR-210`135:20610`, 07:SCR-211`135:20838`, 08:SCR-212`135:21107`, 09:SCR-701`135:21395`, 10:SCR-702`135:21805`, 11:DLG-702`135:22087`, 12:DLG-701`135:22419`, 13:SCR-207`135:22757`
  - hand-off hotspots: [H:PF-03] Dalej jako: operator platformy · ProductProposed → | [H:PF-03] Dalej jako: sprzedawca → | [H:PF-03] ↺ ↺ Koniec scenariusza — od początku
- **PF-04 Rejestracja firmy i KYB** `135:23069` (16 frames): 01:SCR-001`135:23070`, 02:SCR-005`135:23228`, 03:SCR-006`135:23353`, 04:SCR-002`135:23431`, 05:SCR-801`135:23473`, 06:SCR-802`135:23790`, 07:DLG-801`135:24041`, 08:SCR-803`135:24345`, 09:DLG-802`135:24683`, 10:DLG-803`135:25079`, 11:SCR-711`135:25464`, 12:SCR-712`135:25900`, 13:DLG-711`135:26272`, 14:DLG-712`135:26704`, 15:SCR-805`135:27140`, 16:DLG-807`135:27460`
  - hand-off hotspots: [H:PF-04] Dalej jako: administrator firmy · CompanyVerified → | [H:PF-04] Dalej jako: administrator firmy → | [H:PF-04] Dalej jako: operator platformy · KybSubmitted → | [H:PF-04] Utwórz konto firmy → | [H:PF-04] ↺ ↺ Koniec scenariusza — od początku
- **PF-05 Magazyn: PZ, FEFO, WZ, ślad partii** `135:27934` (13 frames): 01:SCR-306`135:27935`, 02:SCR-307`135:28352`, 03:DLG-305`135:28790`, 04:DLG-306`135:29324`, 05:DLG-307`135:29891`, 06:SCR-310`135:30347`, 07:SCR-304`135:30756`, 08:SCR-214`135:31175`, 09:SCR-317`135:31521`, 10:DLG-313`135:31908`, 11:DLG-314`135:32379`, 12:SCR-223`135:32801`, 13:SCR-309`135:33113`
  - hand-off hotspots: [H:PF-05] Zmień partię → | [H:PF-05] ↺ ↺ Koniec scenariusza — od początku
- **PF-06 Logistyka: planowanie, rampy, załadunek, kierowca** `135:33409` (25 frames): 01:SCR-402`135:33410`, 02:DLG-401`135:33832`, 03:SCR-403`135:34323`, 04:DRW-401`135:34704`, 05:DLG-405`135:35326`, 06:DLG-404`135:36002`, 07:DLG-403`135:36644`, 08:SCR-318`135:37065`, 09:SCR-319`135:37471`, 10:DLG-207`135:37910`, 11:DLG-316`135:38208`, 12:SCR-501`135:38687`, 13:DLG-501`135:38794`, 14:SCR-502`135:38965`, 15:SCR-503`135:39110`, 16:DLG-503`135:39202`, 17:SCR-504`135:39397`, 18:SCR-505`135:39523`, 19:DLG-504`135:39597`, 20:SCR-506`135:39747`, 21:SCR-507`135:39822`, 22:SCR-406`135:39892`, 23:DLG-107`135:40306`, 24:SCR-416`135:40763`, 25:SCR-401`135:41060`
  - hand-off hotspots: [H:PF-06] Dalej jako: kierowca → | [H:PF-06] Dalej jako: magazynier · DockSlotProposed → | [H:PF-06] Dalej jako: planista → | [H:PF-06] Dalej: następny krok → | [H:PF-06] Mapa trasy → | [H:PF-06] Plomba → | [H:PF-06] Przebieg planowania → | [H:PF-06] Rejs → | [H:PF-06] ↺ ↺ Koniec scenariusza — od początku
- **PF-07 Faktury i płatności** `135:41519` (10 frames): 01:SCR-109`135:41520`, 02:SCR-110`135:41978`, 03:DLG-010`135:42317`, 04:DLG-108`135:42796`, 05:SCR-111`135:43220`, 06:SCR-112`135:43298`, 07:SCR-108`135:43483`, 08:DLG-109`135:43854`, 09:SCR-226`135:44245`, 10:DLG-214`135:44620`
  - hand-off hotspots: [H:PF-07] Dalej jako: sprzedawca → | [H:PF-07] ↺ ↺ Koniec scenariusza — od początku
- **PF-08 Niedoręczenie, spór i korekta** `135:45101` (14 frames): 01:SCR-504`135:45102`, 02:DLG-506`135:45228`, 03:SCR-505`135:45448`, 04:DLG-504`135:45522`, 05:SCR-108`135:45672`, 06:DLG-106`135:46043`, 07:SCR-123`135:46506`, 08:SCR-214`135:46823`, 09:DLG-209`135:47169`, 10:SCR-723`135:47614`, 11:SCR-724`135:47963`, 12:DLG-107`135:48225`, 13:DLG-721`135:48682`, 14:DLG-010`135:49047`
  - hand-off hotspots: [H:PF-08] Dalej jako: kupujący → | [H:PF-08] Dalej jako: operator platformy → | [H:PF-08] Dalej jako: sprzedawca → | [H:PF-08] Odpowiedz na spór → | [H:PF-08] ↺ ↺ Koniec scenariusza — od początku
- **PF-09 Ryzyko: poziom D i ręczna weryfikacja** `135:49575` (7 frames): 01:SCR-105`135:49576`, 02:SCR-106`135:49918`, 03:SCR-605`135:50227`, 04:SCR-606`135:50532`, 05:DLG-603`135:50837`, 06:DLG-604`135:51185`, 07:SCR-108`135:51539`
  - hand-off hotspots: [H:PF-09] Dalej jako: analityk ryzyka · OrderRiskReview → | [H:PF-09] Dalej jako: kupujący → | [H:PF-09] ↺ ↺ Koniec scenariusza — od początku
- **PF-10 Integracje: import, webhooki, eksporty** `135:51931` (13 frames): 01:SCR-806`135:51932`, 02:DLG-808`135:52252`, 03:DLG-809`135:52638`, 04:SCR-807`135:52995`, 05:SCR-808`135:53280`, 06:DLG-810`135:53530`, 07:SCR-809`135:53915`, 08:DLG-811`135:54297`, 09:SCR-810`135:54709`, 10:DLG-812`135:55000`, 11:DLG-813`135:55343`, 12:SCR-811`135:55663`, 13:SCR-812`135:55985`
  - hand-off hotspots: [H:PF-10] Wyślij test → | [H:PF-10] ↺ ↺ Koniec scenariusza — od początku
- **PF-11 Inwentaryzacja i przesunięcia** `135:56270` (13 frames): 01:SCR-311`135:56271`, 02:DLG-308`135:56520`, 03:SCR-312`135:56830`, 04:DLG-309`135:57159`, 05:SCR-313`135:57535`, 06:SCR-315`135:57810`, 07:DLG-311`135:58055`, 08:SCR-314`135:58339`, 09:DRW-301`135:58593`, 10:SCR-414`135:58923`, 11:DLG-310`135:59246`, 12:SCR-302`135:59617`, 13:DLG-302`135:59991`
  - hand-off hotspots: [H:PF-11] Dalej jako: planista → | [H:PF-11] Punkt zamawiania → | [H:PF-11] ↺ ↺ Koniec scenariusza — od początku
- **PF-12 Analityka i ocena sprzedawcy** `135:60448` (12 frames): 01:SCR-201`135:60449`, 02:SCR-222`135:60819`, 03:SCR-223`135:61176`, 04:SCR-227`135:61488`, 05:SCR-224`135:61708`, 06:SCR-203`135:62065`, 07:SCR-101`135:62350`, 08:SCR-109`135:62747`, 09:SCR-700`135:63205`, 10:SCR-726`135:63521`, 11:SCR-401`135:63899`, 12:SCR-403`135:64280`
  - hand-off hotspots: [H:PF-12] Przebieg planowania → | [H:PF-12] ↺ ↺ Koniec scenariusza — od początku
- **PF-13 Role i dostęp** `135:64675` (13 frames): 01:SCR-804`135:64676`, 02:DLG-804`135:64915`, 03:SCR-008`135:65225`, 04:SCR-004`135:65302`, 05:SCR-007`135:65384`, 06:SCR-101`135:65472`, 07:SCR-009`135:65869`, 08:SCR-010`135:66054`, 09:DLG-805`135:66226`, 10:SCR-731`135:66517`, 11:DLG-732`135:66756`, 12:SCR-700`135:67061`, 13:SCR-711`135:67377`
  - hand-off hotspots: [H:PF-13] Dalej jako: użytkownik → | [H:PF-13] Dalej: następny krok → | [H:PF-13] Zmień role → | [H:PF-13] вход → | [H:PF-13] ↺ ↺ Koniec scenariusza — od początku
- **PF-14 Ceny i ochrona marży** `135:67858` (11 frames): 01:SCR-202`135:67859`, 02:SCR-203`135:68330`, 03:DLG-201`135:68615`, 04:DLG-202`135:69062`, 05:SCR-204`135:69426`, 06:DLG-204`135:69709`, 07:SCR-205`135:70120`, 08:DLG-205`135:70354`, 09:SCR-215`135:70682`, 10:DLG-210`135:70920`, 11:SCR-103`135:71261`
  - hand-off hotspots: [H:PF-14] Dalej jako: kupujący → | [H:PF-14] ↺ ↺ Koniec scenariusza — od początku