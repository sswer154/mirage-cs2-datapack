"""Fetch pinned build-only inputs into the runner temp directory. Never upload them."""
from pathlib import Path
import hashlib
import os
import sys
from urllib.parse import urlsplit
from urllib.request import build_opener, HTTPRedirectHandler, Request

# The server's hotfix, also pinned in 源码/cs2fairplay/挑战平衡.md.
TACZ = "tacz-neoforge-1.21.1-1.1.8-hotfix-r6.jar"
TACZ_CDN = "https://cdn.modrinth.com/data/OypNE65K/versions/wPvGWIj9/" + TACZ
TACZ_SHA256 = "58f6ab47c59218bdb10bb9eee1905b6cd27f3bc98d4af13982a6002a99b1d3e7"
TACZ_SHA512 = ("ce14e985ce16d0517e7b1d41969a244818f46c1e4ae93842c3149963990aa488"
               "692c5372ecc4b71fe560a99794a3f865244dbef5b182beec4411148b4f83c53c")
NEO = "net/neoforged/neoforge/21.1.250/"
NEO_FILES = {
    "neoforge-21.1.250-universal.jar": "1f9cc68fe9ec0416475d34ce76e95a696b9721d5d338168563dab0632c3d2956",
    "neoforge-21.1.250-userdev.jar": "deb6dd1e002aa85406e92501f49d5429cc8eaefe32fc353433e67030c32d8372",
    "neoforge-21.1.250-sources.jar": "a2811d794544ec67dc3fa43b900158f058ea534881ba1c160373554384311a0d",
    "neoforge-21.1.250.module": "c53360e8d7954a7d6550f1322bd6a4b102643754fe6e0263b010602108819040",
    "neoforge-21.1.250.pom": "822e3a4d71f1bb4d9fe76d87ea08298f4e7537583f6e852300e816a3fa0ae247",
}


class NoRedirect(HTTPRedirectHandler):
    def redirect_request(self, *args):
        return None


def fetch(url, hosts, limit=100 * 1024 * 1024):
    parsed = urlsplit(url)
    if parsed.scheme != "https" or parsed.netloc not in hosts or parsed.fragment:
        raise ValueError("dependency URL is not on an approved HTTPS origin")
    request = Request(url, headers={"User-Agent": "sswer154/mirage-cs2-datapack/CI"})
    with build_opener(NoRedirect).open(request, timeout=90) as response:
        data = response.read(limit + 1)
    if len(data) > limit:
        raise ValueError("dependency exceeds the size limit")
    return data


def write_verified(path, data, expected):
    if hashlib.sha256(data).hexdigest() != expected:
        raise ValueError(f"{path.name} SHA-256 mismatch")
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_bytes(data)


def install(directory):
    try:
        url = os.getenv("TACZ_JAR_URL") or TACZ_CDN
        data = fetch(url, {"cdn.modrinth.com", "mediafilez.forgecdn.net", "edge.forgecdn.net"})
        if hashlib.sha512(data).hexdigest() != TACZ_SHA512:
            raise ValueError("TaCZ SHA-512 mismatch")
        write_verified(directory / TACZ, data, TACZ_SHA256)
    except (OSError, KeyError, ValueError, StopIteration) as exc:
        sys.exit(f"::error::Cannot verify {TACZ} ({type(exc).__name__}). Set the TACZ_JAR_URL repository "
                 "variable to its direct Modrinth or CurseForge CDN HTTPS URL. SHA-256 is mandatory.")
    for name, expected in NEO_FILES.items():
        try:
            data = fetch("https://maven.neoforged.net/releases/" + NEO + name, {"maven.neoforged.net"})
            write_verified(directory / "maven" / NEO / name, data, expected)
        except (OSError, ValueError) as exc:
            sys.exit(f"::error::Cannot verify {name} from the NeoForged Maven repository ({type(exc).__name__}).")


if __name__ == "__main__":
    destination = Path(os.environ["RUNNER_TEMP"]) / "cs2-dependencies"
    install(destination)
    with open(os.environ["GITHUB_ENV"], "a", encoding="utf-8") as env:
        print(f"TACZ_JAR={destination / TACZ}", file=env)
        print(f"NEOFORGE_MAVEN={destination / 'maven'}", file=env)
