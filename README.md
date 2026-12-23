![JMRI logo](resources/logo.svg)

# JMRI<sup>®</sup>: Java Model Railroad Interface

Open source tools for model railroad computer control

[![Production release](https://img.shields.io/github/v/release/JMRI/JMRI?filter=%21v*.*.*&label=production)](https://www.jmri.org/download/index.shtml#prod-rel)
[![Production release downloads](https://img.shields.io/github/downloads/JMRI/JMRI/v5.18/total?label=downloads)](https://www.jmri.org/download/index.shtml#prod-rel)

[![Test release](https://img.shields.io/github/v/release/JMRI/JMRI?filter=v*.*.*&label=test)](https://www.jmri.org/download/index.shtml#test-rel)
[![Test release downloads](https://img.shields.io/github/downloads/JMRI/JMRI/latest/total?label=downloads)](https://www.jmri.org/download/index.shtml#test-rel)

[![Development build](https://img.shields.io/badge/development-latest%20build-orange)](https://www.jmri.org/packages-github/master/latest-dev-build-links.html)
[![All-time downloads](https://img.shields.io/github/downloads/JMRI/JMRI/total?label=all-time%20downloads)](https://github.com/JMRI/JMRI/releases)

[![Minimum Java version](https://img.shields.io/badge/dynamic/xml?url=https%3A%2F%2Fraw.githubusercontent.com%2FJMRI%2FJMRI%2Fmaster%2Fpom.xml&query=%2F%2F*%5Blocal-name()%3D'release'%5D&label=java&suffix=%2B)](pom.xml)
[![Newest Java version tested](https://img.shields.io/badge/dynamic/yaml?url=https%3A%2F%2Fraw.githubusercontent.com%2FJMRI%2FJMRI%2Fmaster%2F.github%2Fworkflows%2Fwindows-java25-test.yml&query=%24..%5B%27java-version%27%5D&label=tested%20up%20to%20java)](.github/workflows/windows-java25-test.yml)
![Platforms: Windows, macOS, Linux](https://img.shields.io/badge/platforms-Windows%20%7C%20macOS%20%7C%20Linux-blue)
[![License: GPL-2.0 with linking exception](https://img.shields.io/badge/license-GPL--2.0%20with%20linking%20exception-blue)](LICENSE.txt)

[![Headless CI Tests](https://github.com/JMRI/JMRI/actions/workflows/headless-test.yml/badge.svg?branch=master)](https://github.com/JMRI/JMRI/actions/workflows/headless-test.yml)
[![Windows CI Tests](https://github.com/JMRI/JMRI/actions/workflows/windows-test.yml/badge.svg?branch=master)](https://github.com/JMRI/JMRI/actions/workflows/windows-test.yml)
[![Static Analysis](https://github.com/JMRI/JMRI/actions/workflows/static-analysis.yml/badge.svg?branch=master)](https://github.com/JMRI/JMRI/actions/workflows/static-analysis.yml)
[![Separate Tests](https://github.com/JMRI/JMRI/actions/workflows/run-separate.yml/badge.svg?branch=master)](https://github.com/JMRI/JMRI/actions/workflows/run-separate.yml)

## About

JMRI is a set of tools for controlling a model railroad with a computer. It's for hobbyists who want computer control without having to build a whole system from scratch. Volunteers develop it as an open source project.

- **DecoderPro<sup>®</sup>** manages locomotive rosters and programs DCC decoders.
- **PanelPro™** builds control panels and handles signaling, automation and scripting.
- **DispatcherPro™** dispatches trains and can run them automatically.
- **OperationsPro™** routes freight cars and generates train manifests.
- **SoundPro™** adds audio to the layout.

JMRI is written in Java, and runs on Windows, macOS, Linux and the Raspberry Pi. It's designed to be independent of specific hardware, and supports [many DCC systems and other layout hardware](https://www.jmri.org/help/en/html/hardware/index.shtml).

## Get JMRI

[Download JMRI](https://www.jmri.org/download/index.shtml) from jmri.org, then see the [user help](https://www.jmri.org/help/en/index.shtml).

## Get help

- [jmriusers](https://groups.io/g/jmriusers): user questions and help
- [GitHub issues](https://github.com/JMRI/JMRI/issues): bugs and ideas. **Help > Report Issue...** in any JMRI app starts one with your version details filled in.

## Contribute

Contributions are welcome. See [CONTRIBUTING.md](CONTRIBUTING.md) to build JMRI, run the tests and open a pull request. You can also help with a [donation](https://www.jmri.org/donations.shtml).

## License

JMRI is released under the GNU General Public License v2 with a linking exception. See the [licensing page](https://www.jmri.org/copyright.shtml), which also covers the documentation license.

JMRI<sup>®</sup>, DecoderPro<sup>®</sup>, PanelPro™, DispatcherPro™, OperationsPro™, SoundPro™ and the associated logos are JMRI trademarks.
