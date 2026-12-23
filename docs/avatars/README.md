# The avatars

The eight fighters are our own.

The pictures of Dawnfist, Undertow, Gravehook, Cinderheel and Bramblehorn were supplied by the owner of the project.
Brassjaw, Thunderpalm and Duskveil are modelled and painted by the code in this folder, which can still paint a version of all eight:

- `chars.js`: the shape, colors and light of each fighter.
- `scene.glsl`: the face, the hands, the light and the sky that they share.
- `paint.js`: draws a fighter with WebGL, lays brush strokes over it, and saves the result.

To paint them again, run `python serve.py .` here, open <http://127.0.0.1:8099>, and call for example `await paint("gravehook", 1024, 2, true)` in the
console of the browser. The pictures end up in `out`. Those of 256 pixels can go to `src/main/resources/static/avatars`.
