"""Rasterize the reference emblem at high resolution, then downsample for smooth GUI sampling."""
from pathlib import Path
import re
import xml.etree.ElementTree as ET

from PIL import Image, ImageDraw

directory = Path(__file__).resolve().parent
root = ET.parse(directory / "client-logo.svg").getroot()
path = root.find("{http://www.w3.org/2000/svg}path")
tokens = re.findall(r"[MCZ]|-?\d+(?:\.\d+)?", path.attrib["d"])
left, top, width, height = map(float, root.attrib["viewBox"].split())
supersample = 4
size = (512 * supersample, 414 * supersample)
image = Image.new("RGBA", size)
draw = ImageDraw.Draw(image)
points = []
index = 0
current = None
while index < len(tokens):
    command = tokens[index]
    index += 1
    if command == "M":
        current = tuple(map(float, tokens[index:index + 2]))
        index += 2
        points.append(current)
    elif command == "C":
        coords = list(map(float, tokens[index:index + 6]))
        index += 6
        start = current
        for step in range(1, 101):
            t = step / 100
            inv = 1 - t
            points.append(tuple(inv**3 * start[axis] + 3 * inv**2 * t * coords[axis]
                                + 3 * inv * t**2 * coords[axis + 2] + t**3 * coords[axis + 4]
                                for axis in (0, 1)))
        current = tuple(coords[4:])
    elif command == "Z":
        points.append(points[0])
scaled = [((x - left) / width * size[0], (y - top) / height * size[1]) for x, y in points]
draw.line(scaled, fill=path.attrib["stroke"], width=round(float(path.attrib["stroke-width"]) / width * size[0]), joint="curve")
destination = directory.parent.parent / "src/main/resources/assets/mccheat/textures/gui/logo_mark.png"
image.resize((512, 414), Image.Resampling.LANCZOS).save(destination)
print(destination)
