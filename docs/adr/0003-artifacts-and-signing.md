# 0003. Javadoc, sources and signing

Status: accepted

## Decision

- javadoc gets a named module's dependencies split as javac got them (jpm 0.8.1+ reports the module path /
  class path split): jars that are not modules stay on the class path, because as automatic modules two
  that share a package would stop javadoc. Other projects take their dependencies from the class path
  (`Artifacts`, `Project`).
- Signing with a key file uses a throwaway keyring in a short temporary path, because gpg-agent's socket
  path must fit in about 100 bytes. The folder is made private to the user (on Windows the temp folder
  is already). Removing it afterwards may fail while the agent still holds its socket; it is a temp
  folder either way.
- Sources and javadoc jars are reproducible, as jpm's jars are (jpm's ADR 0022): entries in name order, each
  set to 1980-02-01 00:00 as a local date and time, which zip stores as it is (a time in milliseconds is
  converted with the machine's time zone). javadoc runs with `-notimestamp` and an English JVM
  (`-J-Duser.language=en -J-Duser.country=US`); its `-locale` option alone leaves the page text in the
  machine's language. The Maven Central bundle's entries get the same time.
