# Changelog

The format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/). Versions follow [Semantic Versioning](https://semver.org/).

## Unreleased

### Added

- Build with ten modules, architecture rules, coverage floor and format check.
- Container stack with the profiles `core` and `full`, and scripts that start it, make local secrets and refuse to start on a machine that is too small.
- Health endpoints of the six services and the sandbox.
- Continuous integration with unit, integration, image and security jobs.
