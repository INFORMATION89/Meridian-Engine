# S6: how Solstice gets Meridian on Android

**Status:** recommendation by Opus; the owner approved it on 2026-12-06 (task S6): Option A now, Option C at v0.1. Nothing becomes public without the owner's yes.

## The question

Solstice needs a copy of Meridian's Android library to build against. Where should that copy live?

## Options

| | A. GitHub Release file (recommended now) | B. GitHub Packages | C. Maven Central |
|---|---|---|---|
| What it is | Each Meridian version gets a release page on this repository with one zip file holding the Android library and its notice files. Solstice keeps that zip in its own repository. | GitHub's own package store. Solstice's build downloads Meridian like any other library. | The main public store for Android and Java libraries. |
| Cost | Free | Free for public repositories | Free |
| Accounts or keys | None | Every app that downloads it, Solstice included, needs a GitHub access token in its build, even though the package is public | You need a Sonatype account, proof that you own the name, and a signing key |
| Can a version be taken back? | Yes: delete or replace the release | Yes | **No.** Published versions are permanent |
| Easy for other apps later? | Fair: they copy the zip too | Poor: the token requirement puts people off | Best: one line in their build |
| Other libraries Meridian uses (Ktor, SQLite) | Downloaded automatically from Maven Central, as usual | Same | Same |

## Recommendation

**Option A now, Option C at the first public release (v0.1, task 40-41).**

- A needs no account, no keys and nothing permanent, and it matches the plan's "one GitHub Release per version" (PLAN.md, Releases). It is enough for one app you control.
- B's token requirement would follow Solstice into every build machine, for little gain over A.
- C is the right home once Meridian is ready for other apps, but its permanence makes it a poor fit for a preview that may still change.

## What S7 then does (after your yes)

- CI builds the Android library zip on each tagged version, with Meridian's licence, the third-party notices, and every data source's credit inside it.
- The zip goes into a **draft** release first. A draft is visible only to people with write access. It becomes public only when you say so.
- The README gets a short "Use Meridian in an Android app" section.
- The unverified items stay labelled: physical Android devices and the ARM64 runtime are not yet tested.
