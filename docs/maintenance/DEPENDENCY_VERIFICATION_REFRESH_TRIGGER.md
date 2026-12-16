# Dependency verification metadata refresh trigger

This temporary maintenance pull request requests a review-only Gradle dependency verification metadata candidate.

The workflow is limited to this exact maintenance branch. It must produce the candidate XML, SHA-256 diff and provenance summary as an artifact only. It must not modify this repository branch, commit, push, update another pull request, or deploy anything.

The refreshed workflow allows only the metadata candidate and the four temporary wrapper files created by CI. This file exists only to create an explicit, auditable maintenance pull request event. It is not intended for merge.

Workflow trigger refreshed after the concurrency group was isolated by source commit.
