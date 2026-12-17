# changelog.d

One file per pull request, named after its branch: `save-edits-in-place.md`. It holds the
entries as they will read in `CHANGELOG.md`:

```md
- Save writes your edits back into the file you opened.
```

A file of its own per pull request means two pull requests never edit the same lines.
`scripts/changelog.py` prints what the next section says. Before a release,
`scripts/changelog.py cut <version>` writes the entries into `CHANGELOG.md` and deletes the
files. Edit the wording there, in the same pull request.
