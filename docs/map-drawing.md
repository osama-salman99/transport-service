# A hand-drawn home map (optional)

Without one, the home screen draws its map from the stops' real positions. For a cleaner schematic
(straight stretches, 45° bends, a landmark), store a drawing:

```
curl -X PUT https://transport.example.com/api/settings/map-drawing \
  -H 'Content-Type: application/json' -H 'X-XSRF-TOKEN: …' --data @drawing.json
```

`DELETE` on the same address goes back to the drawn-from-stops map. The drawing lives in the
database (table `map_drawing`), never in the code.

## Shape

Coordinates are in a design space of your choosing, y pointing down; the page scales it to the screen.

```json
{
  "frame":   { "x0": 0, "x1": 300, "y0": 0, "y1": 400 },
  "stretch": { "y0": 150, "y1": 200, "maxPx": 120, "minPx": 40 },
  "lift": 0.14,
  "bend": 30,
  "stations": [
    { "code": "NL:S:9001", "x": 60,  "y": 60,  "label": "Dorpsplein", "side": "r" },
    { "code": "NL:S:9002", "x": 240, "y": 340, "label": "Station",    "side": "t" }
  ],
  "routes": [
    { "line": "5", "z": 1, "trip": "naar-het-station", "badge": [60, 200],
      "pts": [[60, -100], [60, 280], [120, 340], [400, 340]] }
  ],
  "landmarks": [
    { "name": "Vijver", "box": { "x0": 120, "x1": 220, "y0": 80, "y1": 220 },
      "shape": [[10, 0], [30, 10], [32, 60], [20, 100], [4, 80], [0, 30]] }
  ]
}
```

- `frame`: the part that must always be on screen (every stop and its name). Points past it run on
  off the screen's edge.
- `stretch` (optional): a band of y that grows on tall screens; put only straight vertical runs in it.
- `lift`: share of the height kept free under the map, so the stops sit within thumb reach.
- `bend`: corner radius.
- `stations`: `side` is where the name goes: `r`, `l`, `t`, `b`, `tl` or `br`. `on` (a line number)
  puts the stop on that one line rather than in the middle of a bundle. Another stop with the same
  name and a bracketed suffix (e.g. "Station (bus)") joins the same dot.
- `routes`: `pts` are the line's stretches; lines that share a road share the exact same points.
  `z` is drawing order (lower goes underneath), `badge` is near where the line number sits, and
  `trip` is the trip a tap on the line opens.
- `landmarks`: an outline 100 units tall, fitted into `box`, with park drawn round it unless
  `"park": false`.
