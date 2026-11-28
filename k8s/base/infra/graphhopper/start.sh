#!/bin/sh
# GraphHopper bootstrap shared by dev compose and k8s (vault 21 §3.2, note 19 §5.4).
#   GH_MODE=prepare  download the Geofabrik extracts of GH_REGIONS, merge them and keep only drivable highways
#                    (osmium) -> /data/osm/region.osm.pbf; skipped when the file matches GH_REGIONS
#   GH_MODE=import   prepare if needed, then build the graph into /data/graph-cache and exit (k8s Job)
#   GH_MODE=server   (default) prepare + import if needed, then serve :8989 (compose)
# Env:
#   GH_VERSION   GraphHopper release on Maven Central (default 11.0)
#   GH_REGIONS   voivodeships of the demo data (seeds of logistic/inventory/users): Szczecin, Gdańsk/Gdynia,
#                Poznań, Warszawa, Kutno/Łódź, Katowice, Kraków + kujawsko-pomorskie for the A1/S5 corridor
#   GH_PBF_URL   alternative: one ready extract (no merge), e.g. .../europe/poland-latest.osm.pbf
# Changing GH_REGIONS / GH_PBF_URL re-prepares the PBF and drops the old graph (osm_version changes, so the
# logistic matrix cache invalidates itself).
set -eu
GH_VERSION="${GH_VERSION:-11.0}"
GH_REGIONS="${GH_REGIONS:-zachodniopomorskie pomorskie kujawsko-pomorskie wielkopolskie mazowieckie lodzkie slaskie malopolskie}"
GH_GEOFABRIK="${GH_GEOFABRIK:-https://download.geofabrik.de/europe/poland}"
GH_PBF_URL="${GH_PBF_URL:-}"
GH_MODE="${GH_MODE:-server}"
HIGHWAYS="motorway,motorway_link,trunk,trunk_link,primary,primary_link,secondary,secondary_link,tertiary,tertiary_link,unclassified,residential,living_street,service"
OSM=/data/osm
mkdir -p "$OSM" /data/lib /data/graph-cache
WANT="${GH_PBF_URL:-$GH_REGIONS}"

prepare() {
  if [ -s "$OSM/region.osm.pbf" ] && [ "$(cat "$OSM/source.txt" 2>/dev/null)" = "$WANT" ]; then
    return 0
  fi
  echo "[gh] preparing extract: $WANT"
  rm -rf /data/graph-cache/* "$OSM/region.osm.pbf"
  if ! command -v osmium >/dev/null 2>&1 || ! command -v curl >/dev/null 2>&1; then
    echo "[gh] installing osmium-tool (needs root: compose container / k8s prepare init container)"
    apt-get update -qq >/dev/null
    DEBIAN_FRONTEND=noninteractive apt-get install -y -qq --no-install-recommends osmium-tool curl ca-certificates >/dev/null
  fi
  start=$(date +%s)
  files=""
  # Downloads survive flaky networks and container restarts: every error is retried (curl --retry alone skips DNS
  # failures and resets), and a .part file resumes (-C -) instead of starting over. Partial files older than ~20 h
  # may belong to an older daily Geofabrik extract, so they are dropped; a merge that fails drops the sources.
  find "$OSM" -name '*.part' -mmin +1200 -delete 2>/dev/null || true
  DL="curl -fsSL --retry 10 --retry-delay 15 --retry-all-errors --connect-timeout 30 -C -"
  if [ -n "$GH_PBF_URL" ]; then
    if [ ! -s "$OSM/src-single.osm.pbf" ]; then
      $DL -o "$OSM/src-single.part" "$GH_PBF_URL" && mv "$OSM/src-single.part" "$OSM/src-single.osm.pbf"
    fi
    files="$OSM/src-single.osm.pbf"
  else
    for r in $GH_REGIONS; do
      if [ ! -s "$OSM/src-$r.osm.pbf" ]; then
        ( $DL -o "$OSM/src-$r.part" "$GH_GEOFABRIK/$r-latest.osm.pbf" \
            && mv "$OSM/src-$r.part" "$OSM/src-$r.osm.pbf" && echo "[gh] downloaded $r" ) &
      fi
      files="$files $OSM/src-$r.osm.pbf"
    done
    wait
  fi
  for f in $files; do test -s "$f" || { echo "[gh] missing $f" >&2; exit 1; }; done
  # shellcheck disable=SC2086
  osmium merge --overwrite -o "$OSM/merged.osm.pbf" $files || { echo "[gh] merge failed, dropping the sources" >&2; rm -f $files; exit 1; }
  osmium tags-filter --overwrite -o "$OSM/region.osm.pbf" "$OSM/merged.osm.pbf" "w/highway=$HIGHWAYS"
  rm -f "$OSM/merged.osm.pbf"
  echo "$WANT" > "$OSM/source.txt"
  echo "[gh] extract ready in $(( $(date +%s) - start )) s: $(du -h "$OSM/region.osm.pbf" | cut -f1)"
}

prepare
[ "$GH_MODE" = "prepare" ] && exit 0

JAR="/data/lib/graphhopper-web-${GH_VERSION}.jar"
if [ ! -s "$JAR" ]; then
  echo "[gh] downloading graphhopper-web ${GH_VERSION}"
  curl -fsSL --retry 3 -o "$JAR.part" "https://repo1.maven.org/maven2/com/graphhopper/graphhopper-web/${GH_VERSION}/graphhopper-web-${GH_VERSION}.jar"
  mv "$JAR.part" "$JAR"
fi
echo "[gh] $GH_MODE with $(du -h "$OSM/region.osm.pbf" | cut -f1) PBF"
# shellcheck disable=SC2086
exec java ${JAVA_OPTS:--Xms1g -Xmx4g} -jar "$JAR" "$GH_MODE" /config/config.yml
