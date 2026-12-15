"""Stage exactly the portable ZIP and both jpackage installers."""
from pathlib import Path
import os
import re
import shutil


def package_windows(root: Path) -> str:
    gradle = (root / "composeApp/build.gradle.kts").read_text(encoding="utf-8")
    (version,) = re.findall(r'^\s*packageVersion\s*=\s*"([0-9.]+)"', gradle, re.M)
    binaries = root / "composeApp/build/compose/binaries/main-release"
    portable = binaries / "app/MeshExpressive"
    if not (portable / "MeshExpressive.exe").is_file():
        raise FileNotFoundError("Portable launcher missing")

    # Do not publish the launcher or embedded JRE programs as installers.
    installers = []
    for extension in ("exe", "msi"):
        files = [f for f in (binaries / extension).glob(f"*.{extension}") if f.is_file()]
        if len(files) != 1:
            raise RuntimeError(f"Expected one {extension} installer, found {len(files)}")
        installers.extend(files)

    dist = root / "dist"
    dist.mkdir()
    shutil.make_archive(str(dist / f"MeshExpressive-{version}-windows-portable"), "zip", portable)
    for installer in installers:
        shutil.copy2(installer, dist)
    return version


if __name__ == "__main__":
    version = package_windows(Path.cwd())
    if "GITHUB_OUTPUT" in os.environ:
        with open(os.environ["GITHUB_OUTPUT"], "a", encoding="utf-8") as output:
            print(f"version={version}", file=output)
