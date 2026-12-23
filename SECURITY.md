# Security

## Report a security hole

Please do not open a public issue. Use [Report a vulnerability](https://github.com/Joukainen/os_swe_mtg/security/advisories/new), which only
the maintainers can read. Tell what somebody could do with the hole, and how to repeat it. Test on your own computer, not on a server where
others play.

Only the newest version is maintained.

## What is checked automatically

- CodeQL looks for known kinds of holes in the Java and JavaScript code and in the workflows, see `.github/workflows/codeql.yml`.
- Dependabot proposes updates of the libraries, see `.github/dependabot.yml`. It starts when that file is on the default branch.
- The tests check that a player is never told about hidden cards, that everything but the login needs a login, and that the content security
  policy is sent and followed by the pages.

These checks find many common faults, but not all. They do not replace a review by a person who has not written the code.

## What the server keeps

See `src/main/resources/static/security.html`, which the server shows at `/security`.
