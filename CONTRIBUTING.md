# Contributing to JMRI

Thank you for your interest in JMRI. Volunteers develop and maintain the project, and contributions of all sizes are welcome.

This page is a summary. The [Technical Information](https://www.jmri.org/help/en/html/doc/Technical/index.shtml) pages have the details.

- [Ways to contribute](#ways-to-contribute)
- [Ask a question](#ask-a-question)
- [Report a bug or suggest an improvement](#report-a-bug-or-suggest-an-improvement)
- [Set up a development environment](#set-up-a-development-environment)
- [Make a change](#make-a-change)
- [Run the tests](#run-the-tests)
- [Submit a pull request](#submit-a-pull-request)
- [License](#license)

## Ways to contribute

- Report bugs and suggest improvements.
- Add or correct decoder definitions.
- Improve the documentation or the translations.
- Fix bugs and add features.

## Ask a question

- For help with JMRI, use the [jmriusers](https://groups.io/g/jmriusers) group.
- For questions about development, use the [jmri-developers](https://jmri-developers.groups.io/g/jmri) group.

## Report a bug or suggest an improvement

Search the [existing issues](https://github.com/JMRI/JMRI/issues) first. If there is no issue for your subject, [open a new one](https://github.com/JMRI/JMRI/issues/new).

For a bug, include:

- The JMRI version, the Java version and the operating system
- The steps to reproduce the problem
- The result that you expected, and the actual result
- The [JMRI log](https://www.jmri.org/help/en/html/doc/Technical/Logging.shtml), if it shows an error

You can also select **Help > Report Issue...** in a JMRI application. It adds the version details for you.

## Set up a development environment

You need Git, [Ant](https://ant.apache.org), [Maven](https://maven.apache.org) and a Java Development Kit (JDK). The Java badge in the [README](README.md) shows the minimum Java version.

1. [Fork the repository](https://github.com/JMRI/JMRI/fork) on GitHub.
2. Clone your fork, and add the main repository as a remote:

   ```sh
   git clone https://github.com/YOUR-USERNAME/JMRI.git
   cd JMRI
   git remote add upstream https://github.com/JMRI/JMRI.git
   ```

3. Build and start PanelPro:

   ```sh
   ant panelpro
   ```

   To start DecoderPro, use `ant decoderpro`.

Instructions are also available for [command line tools](https://www.jmri.org/help/en/html/doc/Technical/Ant.shtml), [IntelliJ IDEA](https://www.jmri.org/help/en/html/doc/Technical/IntelliJ.shtml), [Eclipse](https://www.jmri.org/help/en/html/doc/Technical/Eclipse.shtml) and [NetBeans](https://www.jmri.org/help/en/html/doc/Technical/NetBeans.shtml).

## Make a change

1. Create a branch from the latest `master`:

   ```sh
   git fetch upstream
   git checkout -b my-branch upstream/master
   ```

2. Make your change. Follow the [recommended practices](https://www.jmri.org/help/en/html/doc/Technical/RP.shtml) and the style of the nearby code.
3. Add or update tests for code changes.
4. If users will notice the change, add a short description to the [draft release note](help/en/releasenotes/current-draft-note.shtml).

[Developing with JMRI](https://www.jmri.org/help/en/html/doc/Technical/gitdeveloper.shtml) describes the Git steps in more detail.

## Run the tests

Run the tests for the packages that you changed. For example:

```sh
mvn test -Dtest='jmri.jmrit.powerpanel.*'
```

See [Unit testing with JUnit](https://www.jmri.org/help/en/html/doc/Technical/JUnit.shtml) for other ways to run tests, and for how to write them.

## Submit a pull request

1. Push your branch to your fork.
2. Open a pull request against the `master` branch of `JMRI/JMRI`.
3. Use a short title that describes the change. In the description, explain the purpose of the change and how you tested it. Link to related issues.

Each pull request starts a set of [automated checks](https://www.jmri.org/help/en/html/doc/Technical/ContinuousIntegration.shtml). If a check fails because of your change, push a correction to the same branch. The checks then run again.

A maintainer reviews the pull request and can ask for changes. At least one approval is necessary before a merge.

## License

JMRI is released under the GNU General Public License v2 with a linking exception. See [LICENSE.txt](LICENSE.txt).
