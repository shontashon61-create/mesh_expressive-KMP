"""Offline release regressions. Run with python tools/qa/test_release_assets.py."""
import os
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest
import zipfile

ROOT = Path(__file__).resolve().parents[2]


class ReleaseAssets(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name)

    def test_only_real_installers_and_portable_zip(self):
        app = self.root / "composeApp"
        bins = app / "build/compose/binaries/main-release"
        paths = ["app/MeshExpressive/MeshExpressive.exe", "app/MeshExpressive/runtime/bin/java.exe",
                 "exe/Mesh-3.1.0.exe", "msi/Mesh-3.1.0.msi"]
        for path in paths:
            (bins / path).parent.mkdir(parents=True, exist_ok=True)
            (bins / path).write_bytes(b"fixture")
        (app / "build.gradle.kts").write_text('packageVersion = "3.1.0"\n', encoding="utf-8")
        package = [sys.executable, ROOT / "tools/ci/package_windows.py"]
        env = dict(os.environ, GITHUB_OUTPUT=str(self.root / "outputs"))
        subprocess.run(package, cwd=self.root, env=env, check=True)
        self.assertEqual((self.root / "outputs").read_text().strip(), "version=3.1.0")
        dist = self.root / "dist"
        archive = "MeshExpressive-3.1.0-windows-portable.zip"
        self.assertEqual({p.name for p in dist.iterdir()}, {archive, "Mesh-3.1.0.exe", "Mesh-3.1.0.msi"})
        with zipfile.ZipFile(dist / archive) as z:
            self.assertIn("MeshExpressive.exe", z.namelist())
            self.assertIn("runtime/bin/java.exe", z.namelist())
        (bins / paths[-1]).unlink()
        failure = subprocess.run(package, cwd=self.root, env=env, text=True, capture_output=True)
        self.assertNotEqual(failure.returncode, 0)
        self.assertIn("Expected one msi installer", failure.stderr)

    def test_parallel_release_and_manual_attach(self):
        # Shell function: no live GitHub, no tokens, no release side effects.
        stub = """
        gh() {
          echo "$*" >> calls
          case "$2" in
            view) [[ -f exists ]] ;;
            create) touch exists; [[ "$MODE" != race ]] ;;
            upload) [[ -f exists ]] ;;
            *) return 1 ;;
          esac
        }
        source "$1" v3.0.0 app.ipa app.ipa.sha256
        """
        for mode, actions in (("new", ["view", "create"]),
                              ("existing", ["view", "upload"]),
                              ("race", ["view", "create", "view", "upload"]),
                              ("manual", ["upload"])):
            with self.subTest(mode=mode):
                cwd = self.root / mode
                cwd.mkdir()
                if mode in ("existing", "manual"):
                    (cwd / "exists").touch()
                for name in ("app.ipa", "app.ipa.sha256"):
                    (cwd / name).write_bytes(b"fixture")
                env = dict(os.environ, MODE=mode, GITHUB_SHA="a" * 40,
                           CREATE_RELEASE="false" if mode == "manual" else "true")
                subprocess.run(["bash", "-c", stub, "test", ROOT / "tools/ci/upload-release-assets.sh"],
                               check=True, cwd=cwd, env=env)
                calls = (cwd / "calls").read_text().splitlines()
                self.assertEqual([line.split()[1] for line in calls], actions)
                self.assertIn("app.ipa app.ipa.sha256", calls[-1])


if __name__ == "__main__":
    unittest.main()
