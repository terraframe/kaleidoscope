#!/usr/bin/env python3
"""
Shrinks an SPN N-Quads export into a small test sample.

  sample-spn.py <in.nq> <out.nq> <percent>

Keeps <percent> of land parcels, chosen by a hash of each parcel's IRI, so the
same data always gives the same sample. Structures located in a dropped parcel
go with it, and so does everything about either: their attributes, geometry
and relationships. Every other object (the study area, flood scenarios,
creeks, roads, lakes, occupancy types) is kept.

Each geometry becomes a point at its first coordinate. The chat only selects
?wkt to draw a map and does no spatial math, so a point is enough for tests.
"""
import re
import sys
import zlib

NS = "https://spn.geoprism.net#"
RDF_TYPE = "http://www.w3.org/1999/02/22-rdf-syntax-ns#type"
AS_WKT = "http://www.opengis.net/ont/geosparql#asWKT"
SF = "http://www.opengis.net/ont/sf#"

TRIPLE = re.compile(r'^<([^>]*)> <([^>]*)> (<[^>]*>|".*?"(?:\^\^<[^>]*>|@\S+)?) ')
WKT = re.compile(r'"((?:<[^>]*>\s*)?)[A-Z]+\s*\(+\s*(-?[\d.eE+-]+)\s+(-?[\d.eE+-]+)[^"]*"')


def main(src, dst, percent):
    lines = [l for l in open(src, encoding="utf-8").read().splitlines() if l.strip()]
    parsed = [TRIPLE.match(l) for l in lines]
    keep = lambda iri: zlib.crc32(iri.encode()) % 10000 < percent * 100

    dropped = {m.group(1) for m in parsed if m and m.group(2) == RDF_TYPE and m.group(3) == f"<{NS}LandParcel>" and not keep(m.group(1))}
    dropped |= {m.group(1) for m in parsed if m and m.group(2) == NS + "LocatedIn" and m.group(1).startswith(NS + "Structure-") and m.group(3)[1:-1] in dropped}
    dropped |= {iri + "Geometry" for iri in list(dropped)}

    out = []
    for line, m in zip(lines, parsed):
        if m and (m.group(1) in dropped or m.group(3)[1:-1] in dropped):
            continue
        if m and m.group(2) == AS_WKT:
            line = WKT.sub(lambda w: '"%sPOINT(%.5f %.5f)"' % (w.group(1), float(w.group(2)), float(w.group(3))), line, count=1)
        elif m and m.group(2) == RDF_TYPE and m.group(3).startswith("<" + SF):
            line = line.replace(m.group(3), f"<{SF}Point>", 1)
        out.append(line)

    with open(dst, "w", encoding="utf-8") as f:
        f.write("\n".join(out) + "\n")

    print(f"Sampled {percent:g}% of land parcels: {len(lines)} -> {len(out)} triples", file=sys.stderr)


if __name__ == "__main__":
    if len(sys.argv) != 4:
        sys.exit(__doc__)
    main(sys.argv[1], sys.argv[2], float(sys.argv[3]))
