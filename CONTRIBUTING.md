# Contributing to JMRI®

This page gets you from a clone to a pull request. The [Technical Info](https://www.jmri.org/help/en/html/doc/Technical/index.shtml) pages have the details.

## Build and run

You'll need a JDK, [Ant](https://ant.apache.org) and [Maven](https://maven.apache.org). The Java badge in the [README](README.md) shows the minimum version.

```sh
git clone https://github.com/JMRI/JMRI.git
cd JMRI
ant panelpro
```

This builds and runs PanelPro. Use `ant decoderpro` for DecoderPro.

See also [building with command line tools](https://www.jmri.org/help/en/html/doc/Technical/Ant.shtml), or set up [IntelliJ IDEA](https://www.jmri.org/help/en/html/doc/Technical/IntelliJ.shtml), [Eclipse](https://www.jmri.org/help/en/html/doc/Technical/Eclipse.shtml) or [NetBeans](https://www.jmri.org/help/en/html/doc/Technical/NetBeans.shtml).

## Run the tests

This runs the tests of one package:

```sh
mvn test -Dtest='jmri.jmrit.powerpanel.*'
```

See [Unit testing with JUnit](https://www.jmri.org/help/en/html/doc/Technical/JUnit.shtml) for more.

## Repository layout

| Directory | What's in it |
|---|---|
| `java/src` | Application source code |
| `java/test` | Tests, with the same layout as `java/src` |
| `help` | User and developer documentation, published to jmri.org |
| `xml` | Decoder definitions, schemas and sample files |
| `resources` | Icons, images and sounds |
| `web` | Web server pages for browser-based throttles, panels and more |
| `jython` | Sample Python scripts |
| `lib` | Third-party libraries |
| `scripts` | Build, packaging and release scripts |

## Open a pull request

Open pull requests against `master`, with tests where it makes sense. These pages help:

- [Working with Git](https://www.jmri.org/help/en/html/doc/Technical/gitdeveloper.shtml)
- [Recommended practices](https://www.jmri.org/help/en/html/doc/Technical/RP.shtml)
- [Continuous integration](https://www.jmri.org/help/en/html/doc/Technical/ContinuousIntegration.shtml): the checks that run on each pull request
- [JavaDoc](https://www.jmri.org/JavaDoc/doc/index.html)

## Ask questions

Questions about development are welcome on the [jmri-developers](https://jmri-developers.groups.io/g/jmri) group.
