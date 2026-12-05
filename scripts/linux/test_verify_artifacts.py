import tempfile
import unittest
from pathlib import Path
import sys

sys.path.insert(0, str(Path(__file__).resolve().parent))
import verify_artifacts as va


class VerifyArtifactsTest(unittest.TestCase):
    def _seed_valid_bundle(self, root: Path) -> None:
        native = root / "lib" / "app" / "resources"
        native.mkdir(parents=True, exist_ok=True)
        (native / "libengine.so").write_bytes(b"ELF")
        (native / "libtdjson.so").write_bytes(b"ELF")
        (root / "paperplay.desktop").write_text("[Desktop Entry]\nName=Paper Play\n")
        (root / "paperplay.png").write_bytes(b"PNG")
        runtime_dir = root / "lib" / "runtime"
        runtime_dir.mkdir(parents=True, exist_ok=True)
        (runtime_dir / "release").write_text('JAVA_VERSION="25.0.3"\nMODULES="java.base jdk.security.auth"\n')

    def test_valid_bundle_passes(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            self._seed_valid_bundle(root)

            def fake_cmd(cmd):
                if cmd[0] == "ldd":
                    return 0, "\tlibc.so.6 => /lib/x86_64-linux-gnu/libc.so.6 (0x0)\n"
                if cmd[0] == "objdump":
                    return 0, "00000000 GLIBC_2.34 memcpy\n00000000 GLIBC_2.35 open\n"
                raise AssertionError(cmd)

            errs = va.verify_bundle(root, max_glibc="2.39", run_cmd=fake_cmd)
            self.assertEqual([], errs)

    def test_rejects_dll_missing_so_ldd_not_found_and_high_glibc(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            self._seed_valid_bundle(root)
            (root / "lib" / "tdjson.dll").write_bytes(b"MZ")

            def bad_cmd(cmd):
                if cmd[0] == "ldd":
                    return 0, "\tlibssl.so.4 => not found\n"
                if cmd[0] == "objdump":
                    return 0, "00000000 GLIBC_2.43 arc4random\n"
                return 0, ""

            errs = va.verify_bundle(root, max_glibc="2.35", run_cmd=bad_cmd)
            joined = "\n".join(errs)
            self.assertIn(".dll", joined)
            self.assertIn("not found", joined)
            self.assertIn("2.43", joined)

    def test_rejects_missing_engine_tdlib_and_desktop(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            errs = va.verify_bundle(root, max_glibc="2.39", run_cmd=lambda _: (0, ""))
            joined = "\n".join(errs)
            self.assertIn("libengine.so", joined)
            self.assertIn("libtdjson.so", joined)
            self.assertIn(".desktop", joined)
            self.assertIn("icon", joined)
            self.assertIn("release", joined)

    def test_ignores_java_desktop_directory_and_checks_runtime_modules(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            self._seed_valid_bundle(root)
            (root / "paperplay.desktop").unlink()
            (root / "lib" / "runtime" / "legal" / "java.desktop").mkdir(parents=True)
            (root / "lib" / "runtime" / "release").write_text('JAVA_VERSION="25.0.3"\nMODULES="java.base"\n')

            errs = va.verify_bundle(
                root,
                max_glibc="2.39",
                run_cmd=lambda _: (0, ""),
            )
            joined = "\n".join(errs)
            self.assertIn(".desktop", joined)
            self.assertIn("jdk.security.auth", joined)


if __name__ == "__main__":
    unittest.main()
