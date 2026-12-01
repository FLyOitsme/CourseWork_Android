"""Report Java declarations without an immediately preceding JavaDoc block.

This lightweight source audit includes package-private and private helpers. It
does not replace the compiler's JavaDoc check, but catches documentation gaps
that the default public-API JavaDoc task does not report.
"""

from __future__ import annotations

import re
from pathlib import Path


ROOT = Path(__file__).resolve().parents[2]
APP = ROOT / "app" / "src" / "main" / "java"
BACKEND = ROOT / "backend"
MODIFIERS = {"public", "protected", "private", "static", "final", "abstract",
             "synchronized", "native", "default", "strictfp"}
CONTROL = {"if", "for", "while", "switch", "catch", "return", "throw", "new",
           "try", "else", "do", "case", "assert", "super", "this"}
TYPE = re.compile(r"\b(class|interface|enum|record)\s+([A-Za-z_$][\w$]*)")


def files() -> list[Path]:
    """Return app, server, and Docker helper sources without generated or test code."""
    return (sorted(APP.rglob("*.java"))
            + sorted(BACKEND.glob("*/src/main/java/**/*.java"))
            + [BACKEND / "docker" / "Healthcheck.java"])


def declaration(line: str) -> str | None:
    """Recognize class and method declaration starts, excluding method calls."""
    source = line.strip()
    if not source or source.startswith(("//", "*", "/*", "@")):
        return None
    found = TYPE.search(source)
    if found and not source.startswith(("return ", "new ")):
        return f"{found.group(1)} {found.group(2)}"
    if "(" not in source or "->" in source or "=" in source.split("(", 1)[0]:
        return None
    prefix = source.split("(", 1)[0].strip()
    if "@" in prefix:
        return None
    if "." in prefix.rsplit(" ", 1)[-1]:
        return None
    parts = prefix.split()
    if not parts or parts[0] in CONTROL:
        return None
    name = parts[-1]
    if name in CONTROL:
        return None
    if len(parts) == 1 and name.isupper():
        return None
    if len(parts) < 2 and not parts[0][0].isupper():
        return None
    if len(parts) >= 2 and parts[0] not in MODIFIERS and not re.match(
            r"(?:void|boolean|byte|short|int|long|float|double|char|String|List|Map|Set|Optional|CompletableFuture|ResponseEntity|java\.|[A-Z])",
            parts[0]):
        return None
    return f"method {name}"


def has_javadoc(lines: list[str], index: int) -> bool:
    """Skip blank and annotation lines immediately before a declaration."""
    cursor = index - 1
    annotation_depth = 0
    while cursor >= 0:
        previous = lines[cursor].strip()
        if not previous:
            cursor -= 1
            continue
        if previous.endswith("*/"):
            return True
        if previous.startswith("@") or annotation_depth > 0:
            annotation_depth += previous.count(")") - previous.count("(")
            cursor -= 1
            continue
        if previous.endswith(")") or previous.endswith("+") or previous.startswith(('"', "'", "+")):
            cursor -= 1
            continue
        return False
    return False


def main() -> None:
    """Print every uncovered declaration and a per-project summary."""
    counts = {"app": [0, 0], "backend": [0, 0]}
    for path in files():
        lines = path.read_text(encoding="utf-8").splitlines()
        project = "app" if path.is_relative_to(APP) else "backend"
        for index, line in enumerate(lines):
            item = declaration(line)
            if item is None:
                continue
            counts[project][0] += 1
            if not has_javadoc(lines, index):
                counts[project][1] += 1
                print(f"{path.relative_to(ROOT)}:{index + 1}: {item}")
    for project, (total, missing) in counts.items():
        print(f"{project}: {total} declarations, {missing} missing JavaDoc")
    if any(missing for _, missing in counts.values()):
        raise SystemExit(1)


if __name__ == "__main__":
    main()
