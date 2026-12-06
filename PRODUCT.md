# Product

<!-- impeccable:product-schema 1 -->

## Platform

web

(The interface is one HTML page running in an Android WebView, inside a Kotlin app installed on the head unit. The design language is the page's own, not Material.)

## Users

One driver, the owner: a white Fiat Argo 2022 1.0 Firefly with a manual gearbox and plate RNH0F33. They drive around Taquara, Três Coroas, Igrejinha and Parobé (Vale do Paranhana, RS), and on the highways between them. They glance at the screen while driving, by day and by night, and touch it with one hand at arm's length.

## Product Purpose

Argo OS replaces the generic screen of an Essgoo 9"/10" Android head unit with one built for this car. It shows navigation with an offline map, the music playing on the phone over Bluetooth, the car's information, and notifications. Success: the driver understands what matters in a quick glance, without fighting the interface, and the head unit doesn't stutter.

## Positioning

It is made for one car, one driver and one region, not for every car. The plate, the model, the offline map of the four towns and their roads are the subject itself. Generic launchers can't copy that truthfully.

## Operating Context

- In the car, driving: quick glances, touch while moving, sun on the screen by day, a dark cabin at night.
- The screen is landscape, about 1024×600 (the layout scales from a 1280-wide stage).
- Music comes from Spotify on the phone through Bluetooth (A2DP/AVRCP). The app reads it through notification access.
- GPS comes from the head unit itself.
- During testing the app runs as an ordinary Android app (you can leave and come back). It may become the HOME screen later.

## Capabilities and Constraints

- **Very weak hardware**: about 1 GB of RAM, a weak CPU and GPU. Every screen change must be instant. No backdrop-filter, heavy blur, big continuous animations or large images.
- The 3D car stays, as simple as possible: a hatchback silhouette made of a few extruded shapes, in the style of the first sketch. No detailed models.
- The navigation screen stays as it was: 3D road, map in PiP, turn card, speed and limit, suggested gear, ETA, mini player.
- **Priority while driving: navigation and map**, ahead of music and car data.
- Navigation: offline OpenStreetMap map (region.json) drawn with Canvas2D, Dijkstra routing, rerouting, next-turn card, speed limit, ETA.
- Music: title, artist, progress, play/pause/next/previous, source picker. Volume uses the system's path.
- Notifications: a banner that ducks the volume and then restores it.
- Self-update through GitHub (dist/version.json + dist/argo-os.apk).
- Car data is estimated (fuel and range by distance, trip, average speed, maintenance reminders). The car has no OBD connected.
- Language: Brazilian Portuguese.

## Brand Commitments

- Name: "Argo OS".
- Plate RNH0F33 in the Mercosul standard, where the car appears.
- The base is the existing design (dark, red accent, Tesla-inspired). The owner rejected a full redesign: the work is refinement of that design. Color and positions may change, but the navigation system may not.

## Evidence on Hand

- web/region.json: real OSM map of the region.
- The car's real details: Argo 2022 1.0 Firefly, manual, white, RNH0F33.
- Demo tracks and notifications in browser mode are synthetic. In the APK only real data appears.
- There is no real OBD data: nothing may look like a sensor reading when it's an estimate.

## Product Principles

1. A quick glance is enough: the most important information is read in under a second.
2. Navigation comes first. Everything else gives way when there's a route.
3. Lightness is a feature: on this head unit, smooth beats pretty.
4. Honesty with data: an estimate looks like an estimate, and missing data looks missing.
5. It's this car, not any car.

## Accessibility & Inclusion

Large touch targets (at least 56px) for use while moving. High contrast legible in sunlight. Text big enough to read at arm's length. Nothing that depends only on color.
