# Pictograms (spec 003 AC-52, ADR-0016)

The task pictograms are a hand-picked subset of
[Mulberry Symbols](https://github.com/mulberrysymbols/mulberry-symbols)
(© Steve Lee, CC BY-SA 4.0; see `NOTICE` at the repository root).

- `symbols.tsv` maps each Mulberry file (`EN/<file>.svg`) to the id a task
  stores and to its picker category. The id is the file name made to fit
  `[a-z0-9_]{1,64}` (for example `brush_teeth_,_to.svg` -> `brush_teeth`).
- The picture of id `x` is `shared/ui/src/commonMain/composeResources/drawable/pict_x.xml`.
- Its Danish search words are the string array `pict_x` in
  `shared/ui/src/commonMain/composeResources/values/pictograms.xml`, the first
  one is the name the picker shows. The words are ours; the owner checks them.
- The category of each id is listed in
  `shared/ui/src/commonMain/kotlin/app/stow/ui/pictogram/PictogramSet.kt`.

## How the drawables were made

Nothing here is part of the Gradle build. The conversion ran once from a
scratch directory outside the repository:

```sh
git clone --depth 1 https://github.com/mulberrysymbols/mulberry-symbols /tmp/mulb/repo
mkdir /tmp/s2v && cd /tmp/s2v && npm init -y && npm install svg2vectordrawable@2.9.1  # MIT
cp <repo>/tools/pictograms/convert.js /tmp/s2v/
tail -n +2 <repo>/tools/pictograms/symbols.tsv | while IFS=$'\t' read -r file id category; do
  python3 -I <repo>/tools/pictograms/inline_css.py "/tmp/mulb/repo/EN/$file.svg" "/tmp/pre-$id.svg"
  node /tmp/s2v/convert.js "/tmp/pre-$id.svg" "<repo>/shared/ui/src/commonMain/composeResources/drawable/pict_$id.xml"
done
```

1. `inline_css.py` writes the paint of every shape on the shape itself: the
   `<style>` class rules, `style=""` and the fill and stroke a shape inherits
   from its groups (the converter drops styles and group paint). It changes no
   path and no colour.
2. `convert.js` runs svg2vectordrawable (2 decimals in an 850-unit viewport,
   black fill where the SVG has none, as SVG does) and sets the intrinsic size
   to 48 dp; the viewport, and so the drawing, stays the same.

Each result was checked by rendering the original SVG and the drawable (turned
back into SVG) with resvg and comparing the pixels: no symbol differed in more
than 0.3 % of its pixels (anti-aliasing). Symbols that use features a vector
drawable cannot show (dashed strokes, gradients, masks, text) were not picked.

`compare.js` is that check (`npm install @resvg/resvg-js@2` in the scratch
directory, then `node compare.js <file>.svg pict_<id>.xml` prints the share of
differing pixels).
