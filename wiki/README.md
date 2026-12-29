# Meridian Wiki source

This folder is the source for the [Meridian Wiki](https://github.com/INFORMATION89/Meridian-Engine/wiki). The Wiki is the help for people using Meridian: the menu bar app, the command line and the library. Write it for someone who wants to get something done, not for contributors.

## What goes here

- How to open, use and fix each way of running Meridian, as it works on `main` or in a build people already have.
- Where the data comes from and what Meridian keeps.

Plans, architecture, research, evidence and progress notes go in the repository instead: `PLAN.md`, `docs/ROADMAP.md`, `continue.md` and `docs/`. The pages the Wiki had before December 2026 are in `docs/history/wiki-2026-12/`.

When a change adds or changes something people see, update the page that describes it in the same pull request. Follow [docs/WRITING.md](../docs/WRITING.md).

## Publishing

- Change these files through a branch and pull request like any other file.
- When the change merges to `main`, `.github/workflows/publish-wiki.yml` copies every page here except this README to the native Wiki.
- The workflow doesn't delete Wiki pages that are missing here. To retire a page, add its name to the removal list in the workflow.
- Page names become Wiki addresses: `Menu-bar-app.md` is published at `/wiki/Menu-bar-app`. Apps link to these addresses, so rename a page only together with the links to it.

## One-time setup

The workflow needs a repository secret named `WIKI_TOKEN`: a classic personal access token with the `public_repo` scope. It is already set. If it ever needs replacing, add the new token under **Settings → Secrets and variables → Actions**. Never commit it or paste it anywhere else.
