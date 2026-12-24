import re, sys, zipfile
from pathlib import Path

root = Path(__file__).resolve().parent
main = root / "android/app/src/main"
kt = main / "kotlin/com/example/wordbot"

for f in [root / "lib/main.dart", kt / "MainActivity.kt", kt / "BotService.kt"]:
    if not f.exists():
        sys.exit(f"ملف ناقص: {f}")

xml = main / "res/xml/service.xml"
xml.parent.mkdir(parents=True, exist_ok=True)
xml.write_text(
    """<accessibility-service xmlns:android="http://schemas.android.com/apk/res/android"
    android:accessibilityEventTypes="typeWindowStateChanged"
    android:accessibilityFeedbackType="feedbackGeneric"
    android:canPerformGestures="true"
    android:canTakeScreenshot="true"
    android:canRetrieveWindowContent="true"/>
""",
    encoding="utf-8",
)

manifest = main / "AndroidManifest.xml"
text = manifest.read_text(encoding="utf-8")
service = """    <service android:name=".BotService" android:exported="false"
            android:permission="android.permission.BIND_ACCESSIBILITY_SERVICE">
            <intent-filter>
                <action android:name="android.accessibilityservice.AccessibilityService"/>
            </intent-filter>
            <meta-data android:name="android.accessibilityservice"
                android:resource="@xml/service"/>
        </service>
    </application>"""
if ".BotService" not in text:
    manifest.write_text(text.replace("</application>", service, 1), encoding="utf-8")

gradle = root / "android/app/build.gradle.kts"
if not gradle.exists():
    gradle = root / "android/app/build.gradle"
g = gradle.read_text(encoding="utf-8")
g, n = re.subn(
    r"minSdk(Version)?\s*=?\s*(flutter\.minSdkVersion|\d+)", "minSdk = 33", g
)
if n == 0:
    sys.exit("لم أجد minSdk، عدّله يدويًا إلى 33")
gradle.write_text(g, encoding="utf-8")

(root / "test/widget_test.dart").unlink(missing_ok=True)

skip = {"build", ".dart_tool", ".gradle", ".idea", "local.properties"}
out = root.parent / "wordbot.zip"
with zipfile.ZipFile(out, "w", zipfile.ZIP_DEFLATED) as z:
    for f in root.rglob("*"):
        rel = f.relative_to(root)
        if f.is_file() and not skip.intersection(rel.parts):
            z.write(f, Path("wordbot") / rel)
print("تم:", out)
