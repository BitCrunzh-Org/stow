// node convert.js in.svg out.xml : SVG -> Android vector drawable (svg2vectordrawable), 48dp intrinsic size.
const fs = require('fs');
const s2v = require('svg2vectordrawable');
const [src, dst] = process.argv.slice(2);
s2v(fs.readFileSync(src, 'utf8'), { floatPrecision: 2, fillBlack: true }).then((xml) => {
  xml = xml.replace(/android:width="[^"]+"/, 'android:width="48dp"').replace(/android:height="[^"]+"/, 'android:height="48dp"');
  fs.writeFileSync(dst, xml + (xml.endsWith('\n') ? '' : '\n'));
}).catch((e) => { console.error(src, e); process.exit(1); });
