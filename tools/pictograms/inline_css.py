"""Resolve <style> class rules and style="" into SVG presentation attributes (no drawing change)."""
import re
import sys
import xml.etree.ElementTree as ET

NS = "http://www.w3.org/2000/svg"
ET.register_namespace("", NS)


def props(text):
    out = {}
    for part in text.split(";"):
        if ":" in part:
            k, v = part.split(":", 1)
            out[k.strip()] = v.strip()
    return out


def main(src, dst):
    root = ET.parse(src).getroot()
    rules = []  # (class, props) in source order
    for style in root.iter(f"{{{NS}}}style"):
        css = re.sub(r"/\*.*?\*/", "", style.text or "", flags=re.S)
        for sel, body in re.findall(r"([^{}]+)\{([^}]*)\}", css):
            p = props(body)
            for s in sel.split(","):
                s = s.strip()
                if not re.fullmatch(r"\.[\w-]+", s):
                    sys.exit(f"unsupported selector {s!r} in {src}")
                rules.append((s[1:], p))
    for parent in list(root.iter()):
        for child in list(parent):
            if child.tag == f"{{{NS}}}style":
                parent.remove(child)
    for el in root.iter():
        merged = {}
        classes = (el.get("class") or "").split()
        for cls, p in rules:
            if cls in classes:
                merged.update(p)
        merged.update(props(el.get("style") or ""))
        for k, v in merged.items():
            el.set(k, v)
        el.attrib.pop("class", None)
        el.attrib.pop("style", None)
    push_down(root, {})
    ET.ElementTree(root).write(dst, encoding="unicode")


INHERITED = ("fill", "stroke", "stroke-width", "stroke-linecap", "stroke-linejoin", "stroke-miterlimit",
             "fill-rule", "fill-opacity", "stroke-opacity")
SHAPES = {"path", "circle", "ellipse", "rect", "polygon", "polyline", "line"}


def push_down(el, inherited):
    """Write the inherited paint of every shape on the shape itself; groups keep none of it."""
    tag = el.tag.split("}")[-1]
    if tag == "g" and ("transform" in el.attrib or "opacity" in el.attrib):
        sys.exit(f"group transform/opacity not handled: {el.attrib}")
    own = {k: el.get(k) for k in INHERITED if el.get(k) is not None}
    current = {**inherited, **own}
    if tag in SHAPES:
        current.setdefault("fill", "#000000")
        for k, v in current.items():
            el.set(k, v)
    elif tag in ("g", "svg"):
        for k in own:
            del el.attrib[k]
    for child in el:
        push_down(child, current)


main(sys.argv[1], sys.argv[2])
