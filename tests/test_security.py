from pathlib import Path
import re
import shutil
import subprocess
import xml.etree.ElementTree as ET

import pytest

ROOT_DIR = Path(__file__).resolve().parents[1]
ANDROID_DIR = ROOT_DIR / "android"
ANDROID_MAIN = ANDROID_DIR / "app" / "src" / "main"
ANDROID_ATTR = "{http://schemas.android.com/apk/res/android}"


def test_env_example_exists_and_safe():
    env_example = ROOT_DIR / ".env.example"
    assert env_example.exists(), ".env.example must exist at repository root"
    content = env_example.read_text(encoding="utf-8")

    # Ensure no real keys or sensitive tokens are present in .env.example
    assert not re.search(r"sk-[A-Za-z0-9]{20,}", content), "Found potential OpenAI key in .env.example"
    assert not re.search(r"gh[pousr]_[A-Za-z0-9]{20,}", content), "Found potential GitHub token in .env.example"
    assert not re.search(r"AKIA[0-9A-Z]{16}", content), "Found potential AWS key in .env.example"


def test_gitignore_covers_env():
    gitignore = ROOT_DIR / ".gitignore"
    assert gitignore.exists(), ".gitignore must exist"
    content = gitignore.read_text(encoding="utf-8")
    lines = [line.strip() for line in content.splitlines() if line.strip() and not line.startswith("#")]
    assert ".env" in lines, ".gitignore must explicitly ignore .env"
    assert "!.env.example" in lines, ".gitignore must whitelist .env.example"


def test_security_report_exists():
    report = ROOT_DIR / "docs" / "security-check.md"
    assert report.exists(), "docs/security-check.md must exist"
    content = report.read_text(encoding="utf-8")
    assert "Audit Scope" in content
    assert "Findings" in content


def test_android_manifest_security():
    manifest = ET.parse(ANDROID_MAIN / "AndroidManifest.xml")
    application = manifest.find("application")
    assert application is not None, "AndroidManifest.xml must declare an application"
    expected = {
        "allowBackup": "false",
        "usesCleartextTraffic": "false",
        "networkSecurityConfig": "@xml/network_security_config",
    }
    for name, value in expected.items():
        assert application.get(ANDROID_ATTR + name) == value, f"Application must set android:{name}={value}"

    for receiver in manifest.iter("receiver"):
        name = receiver.get(ANDROID_ATTR + "name")
        assert receiver.get(ANDROID_ATTR + "exported") == "false", f"Receiver {name} must disable export"


def test_android_network_security_config():
    path = ANDROID_MAIN / "res" / "xml" / "network_security_config.xml"
    assert path.is_file(), "Android network security config must exist"
    config = ET.parse(path).getroot()
    assert config.tag == "network-security-config"
    base = config.find("base-config")
    assert base is not None and base.get("cleartextTrafficPermitted") == "false"
    assert all(node.get("cleartextTrafficPermitted", "false") == "false" for node in config.iter())
    assert base.find("trust-anchors/certificates[@src='system']") is not None
    assert all(cert.get("src") == "system" for cert in config.iter("certificates")), (
        "Android must trust only system CA certificates"
    )


def test_android_release_enables_shrinking():
    path = ANDROID_DIR / "app" / "build.gradle"
    content = re.sub(r"/\*.*?\*/|//[^\n]*", "", path.read_text(encoding="utf-8"), flags=re.DOTALL)
    release = re.search(r"\bbuildTypes\s*\{\s*(?:[^{}]|\{[^{}]*\})*?\brelease\s*\{([^{}]*)\}", content)
    assert release is not None, "Android build.gradle must define a release build type"
    for option in ("minifyEnabled", "shrinkResources"):
        values = re.findall(rf"(?m)^\s*{option}\s+(true|false)\s*;?[^\S\n]*$", release[1])
        assert values == ["true"], f"Android release must set {option} true"


def test_android_gitignore_covers_credentials():
    content = (ANDROID_DIR / ".gitignore").read_text(encoding="utf-8")
    rules = {line.strip() for line in content.splitlines()}
    for pattern in ("app/google-services.json", "*.jks", "*.keystore"):
        assert pattern in rules, f"android/.gitignore must ignore {pattern}"


def test_google_services_config_is_not_tracked():
    git = shutil.which("git")
    if git is None or not (ROOT_DIR / ".git").exists():
        pytest.skip("Checking tracked files requires Git and a repository checkout")
    tracked = subprocess.run(
        [git, "ls-files", "-z", "--", ":(glob)**/google-services.json"],
        cwd=ROOT_DIR,
        check=True,
        capture_output=True,
    ).stdout
    assert not tracked, "google-services.json must not be tracked"


def test_android_sources_do_not_contain_api_keys():
    key_patterns = {
        "Gemini/Google": re.compile(r"AIza[0-9A-Za-z_-]{35}"),
        "OpenAI": re.compile(r"sk-[A-Za-z0-9]{20,}"),
        "AWS": re.compile(r"AKIA[0-9A-Z]{16}"),
    }
    assert ANDROID_MAIN.is_dir(), "Android main source directory must exist"
    for path in sorted(ANDROID_MAIN.rglob("*")):
        if path.is_file() and path.suffix in {".kt", ".java", ".xml"}:
            content = path.read_text(encoding="utf-8")
            for provider, pattern in key_patterns.items():
                assert not pattern.search(content), f"Potential {provider} key in {path.relative_to(ROOT_DIR)}"


def test_nutrition_repository_keeps_api_key_out_of_query_string():
    path = ANDROID_MAIN / "java" / "vn" / "team03" / "bepnha" / "NutritionRepository.kt"
    content = path.read_text(encoding="utf-8")
    assert not re.search(r"\bapi_key\s*=", content, re.IGNORECASE), (
        "NutritionRepository.kt must keep the USDA FDC API key out of the query string"
    )
