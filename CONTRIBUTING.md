# Contributing to Crusher Bass Control

Thank you for your interest in contributing! Whether it's a bug fix, a new UI translation, a better DSP tuning preset, or support for additional Skullcandy models, pull requests are very welcome.

## Getting Started

1. Fork the repository and create a feature branch from `main`:
   ```bash
   git checkout -b feat/my-improvement
   ```
2. Make your changes and run the unit tests before opening a PR:
   - **Android:**
     ```bash
     ./gradlew :app:testDebugUnitTest
     ```
   - **Desktop Python:**
     ```bash
     cd desktop-python
     python -m unittest test_desktop_app.py -v
     ```
3. Keep PRs focused and include a short description of what changed and how you tested it.

## Adding a New UI Language

- **Android:** Add the enum entry in `app/src/main/java/com/crusher/basscontrol/data/BassModels.kt` (`AppLanguage`) and the translation block in `app/src/main/java/com/crusher/basscontrol/ui/AppStrings.kt`.
- **Desktop Python:** Add the enum entry in `desktop-python/models.py` (`AppLanguage`) and the matching dictionary in `desktop-python/i18n.py`. Run `test_desktop_app.py` to verify all keys match.
