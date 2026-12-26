import json
import tempfile
import unittest
import zipfile
from pathlib import Path

from collect_android_apks import collect


class CollectAndroidApksTest(unittest.TestCase):
    def test_collects_universal_apk_and_rejects_splits(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            self.metadata(root, "standardRelease", ["universal"])
            with self.assertRaises(ValueError):
                collect(root, root / "bad", "14.0.0-rc0", "foss")
            (root / "stale.apk").write_bytes(b"stale")
            collect(root, root / "dist", "14.0.0-rc0", "release")
            self.assertEqual({"Metrolist.apk"}, {path.name for path in (root / "dist").iterdir()})
            self.assertEqual(b"universal", (root / "dist/Metrolist.apk").read_bytes())
            self.metadata(root, "standardRelease", ["universal", "arm64-v8a"])
            with self.assertRaises(ValueError):
                collect(root, root / "split", "14.0.0-rc0", "release")
            self.metadata(root, "standardRelease", ["arm64-v8a"])
            with self.assertRaises(ValueError):
                collect(root, root / "split", "14.0.0-rc0", "release")
            self.assertFalse((root / "split").exists())

    def test_debug_and_invalid_metadata(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            metadata = self.metadata(root, "standardDebug", ["universal"])
            collect(root, root / "dist", "14.0.0-rc0", "debug")
            self.assertTrue((root / "dist/metrolist-android-14.0.0-rc0-debug.apk").is_file())
            with self.assertRaises(ValueError):
                collect(root, root / "bad", "14.0.0-rc0", "release")
            with self.assertRaises(ValueError):
                collect(root, root / "bad", "14.0.0", "debug")
            metadata["elements"].append(metadata["elements"][0])
            (root / "output-metadata.json").write_text(json.dumps(metadata))
            with self.assertRaises(ValueError):
                collect(root, root / "bad", "14.0.0-rc0", "debug")
            metadata["elements"] = [dict(metadata["elements"][0], outputFile="../outside.apk")]
            (root / "output-metadata.json").write_text(json.dumps(metadata))
            with self.assertRaises(ValueError):
                collect(root, root / "bad", "14.0.0-rc0", "debug")

    def test_nightly_build_metadata_version(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            metadata = self.metadata(root, "standardRelease", ["universal"])
            metadata["elements"][0]["versionName"] = "14.0.0+abcdef0"
            (root / "output-metadata.json").write_text(json.dumps(metadata))
            collect(root, root / "dist", "14.0.0+abcdef0", "release")
            self.assertTrue((root / "dist/Metrolist.apk").is_file())
            with self.assertRaises(ValueError):
                collect(root, root / "other", "14.0.0", "release")

    def test_foss_apk_has_no_updater_tracking_or_revision(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            self.metadata(root, "fossRelease", ["universal"])
            apk = root / "androidApp-universal-fossRelease.apk"
            for entries, accepted in (
                ({"classes.dex": b"Lcom/metrolist/android/App;"}, True),
                ({"classes.dex": b"", "classes2.dex": b"Lrikka/shizuku/Shizuku;"}, False),
                ({"classes.dex": b"https://key@o1.ingest.de.sentry.io/2"}, False),
                ({"META-INF/version-control-info.textproto": b"revision"}, False),
            ):
                with self.subTest(entries=entries):
                    with zipfile.ZipFile(apk, "w") as archive:
                        for name, content in entries.items():
                            archive.writestr(name, content)
                    if accepted:
                        collect(root, root / "dist", "14.0.0-rc0", "foss")
                    else:
                        with self.assertRaises(ValueError):
                            collect(root, root / "dist", "14.0.0-rc0", "foss")

    @staticmethod
    def metadata(root, variant, abis):
        elements = []
        for abi in abis:
            name = f"androidApp-{abi}-{variant}.apk"
            (root / name).write_bytes(abi.encode())
            elements.append({
                "filters": [] if abi == "universal" else [{"filterType": "ABI", "value": abi}],
                "versionName": "14.0.0-rc0",
                "outputFile": name,
            })
        metadata = {"variantName": variant, "elements": elements}
        (root / "output-metadata.json").write_text(json.dumps(metadata))
        return metadata


if __name__ == "__main__":
    unittest.main()
