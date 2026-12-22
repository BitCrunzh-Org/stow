// node compare.js orig.svg drawable.xml : renders both at 170 px and prints the share of differing pixels.
const fs = require('fs');
const { Resvg } = require('@resvg/resvg-js');
const [svgPath, xmlPath] = process.argv.slice(2);
const xml = fs.readFileSync(xmlPath, 'utf8');
const attr = (s, n) => { const m = s.match(new RegExp('android:' + n + '="([^"]*)"')); return m ? m[1] : null; };
const color = (argb) => { const a = parseInt(argb.slice(1, 3), 16) / 255; return ['#' + argb.slice(3), a]; };
const vw = attr(xml, 'viewportWidth'), vh = attr(xml, 'viewportHeight');
let body = '';
for (const p of xml.match(/<path[\s\S]*?\/>/g) || []) {
  const a = [];
  const f = attr(p, 'fillColor');
  if (f) { const [c, o] = color(f); a.push(`fill="${c}" fill-opacity="${o}"`); } else a.push('fill="none"');
  const s = attr(p, 'strokeColor');
  if (s) { const [c, o] = color(s); a.push(`stroke="${c}" stroke-opacity="${o}" stroke-width="${attr(p, 'strokeWidth') || 0}"`); }
  const cap = attr(p, 'strokeLineCap'); if (cap) a.push(`stroke-linecap="${cap}"`);
  const join = attr(p, 'strokeLineJoin'); if (join) a.push(`stroke-linejoin="${join}"`);
  const ml = attr(p, 'strokeMiterLimit'); if (ml) a.push(`stroke-miterlimit="${ml}"`);
  if (attr(p, 'fillType') === 'evenOdd') a.push('fill-rule="evenodd"');
  body += `<path d="${attr(p, 'pathData')}" ${a.join(' ')}/>`;
}
const back = `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 ${vw} ${vh}" width="${vw}" height="${vh}">${body}</svg>`;
const render = (svg) => new Resvg(svg, { fitTo: { mode: 'width', value: 170 }, background: 'white' }).render();
const A = render(fs.readFileSync(svgPath)), B = render(back);
if (A.width !== B.width || A.height !== B.height) { console.log('SIZE', A.width, A.height, B.width, B.height); process.exit(0); }
const pa = A.pixels, pb = B.pixels; let diff = 0;
for (let i = 0; i < pa.length; i += 4) {
  const d = Math.max(Math.abs(pa[i] - pb[i]), Math.abs(pa[i + 1] - pb[i + 1]), Math.abs(pa[i + 2] - pb[i + 2]));
  if (d > 48) diff++;
}
let ink = 0; for (let i = 0; i < pa.length; i += 4) if (pa[i] + pa[i + 1] + pa[i + 2] < 720) ink++;
console.log((diff / (pa.length / 4) * 100).toFixed(3), 'ink', (ink / (pa.length / 4) * 100).toFixed(1));
