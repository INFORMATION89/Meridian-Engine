# Plan

Meridian is a weather engine that other apps use as a library. The full plan is the [master plan](../PLAN.md), and the task list is [continue.md](../continue.md).

## Must stay true

Going against one of these is always the owner's decision. Each one comes from the [project rules](../RULES.md) or the master plan.

- **A library, with no screens of its own.** Apps depend on Meridian, never the other way around.
- **Runs on the person's device.** No hosted service, account, analytics or tracking without the owner.
- **No AI inside the engine.**
- **Honest data.** Every value says where it came from, and missing or old data is never hidden.
- **Original work.** The [clean-room policy](../CLEAN_ROOM.md) decides which sources may be used.
- **Kotlin Multiplatform core** ([ADR-0003](decisions/ADR-0003-approved-production-technology-baseline.md)).
