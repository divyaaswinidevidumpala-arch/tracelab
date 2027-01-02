# Execution worker image release

This procedure describes the protected CI release build for
`Dockerfile.execution-worker`. It does not publish or deploy an image by
itself. Release jobs must build from a reviewed commit in a fresh checkout;
never build release artifacts from a developer worktree.

## Protected build

Run this job only for an explicitly approved release ref in a protected
GitHub Actions environment. Do not expose registry credentials or OIDC signing
permissions to pull requests or untrusted branches. Check out the exact
reviewed commit, verify the expected repository and ref, and fail if the
checkout contains tracked or untracked changes. Record the full commit hash.

Grant only `contents: read` and the registry permissions needed to push the
worker artifact. Use short-lived, read-only package-feed credentials only if
the build requires them; pass them as BuildKit secrets, never build arguments.
Build for the production platform (`linux/amd64` unless the release target
changes) with `--pull --no-cache`. Keep both `FROM` references in the
Dockerfile digest-pinned and review base-image changes independently.

Example protected-job commands (Bash, from `tracelab-backend`):

```bash
set -euo pipefail
test -z "$(git status --porcelain --untracked-files=all)"
revision="$(git rev-parse HEAD)"
test -n "${WORKER_REGISTRY:?Set the approved registry in the protected environment}"
image="${WORKER_REGISTRY}/tracelab-java-worker:${revision}"
metadata="${RUNNER_TEMP}/worker-build-metadata.json"

docker buildx build \
  --platform linux/amd64 \
  --pull --no-cache \
  --file Dockerfile.execution-worker \
  --tag "${image}" \
  --attest "type=sbom,generator=docker/buildkit-syft-scanner@sha256:a190379321cf51fba8c284a1834555b55e7bf58d577d574db23370461defc430" \
  --provenance=mode=max \
  --metadata-file "${metadata}" \
  --push .

digest="$(jq -er '."containerimage.digest"' "${metadata}")"
image_ref="${WORKER_REGISTRY}/tracelab-java-worker@${digest}"
printf 'WORKER_IMAGE=%s\n' "${image_ref}" >> "${GITHUB_OUTPUT}"
```

The sample requires Buildx/BuildKit, `jq`, `WORKER_REGISTRY`, and a registry
login established by the protected job's short-lived identity. Pin the
BuildKit SBOM generator by digest as shown; do not silently substitute a
floating generator tag. The immutable digest from the build metadata, not the
commit tag, is the subject for every scan, attestation, signature, and later
deployment configuration. Do not use the example's `--push` command for local
validation.

## Verification gates and retained evidence

Before approval, verify that BuildKit provenance:

- names the exact reviewed commit and `linux/amd64` platform;
- lists both exact `@sha256:` base references from the Dockerfile as materials;
- has no dirty source, undeclared build context, or embedded credentials.

Verify the SBOM is attached to and names the same immutable worker digest.
Retain the build metadata, provenance, SBOM, scanner output, and test results
as CI artifacts associated with the commit and digest. Run the approved
Trivy OS and Java scan on the digest and fail on findings outside the
release policy. Generate an independent CycloneDX SBOM for comparison if
required by policy. Run the Docker/JDI isolation tests against the exact
image digest proposed for release; do not rely on an earlier local candidate.

## Cosign prerequisites and signing

Use Cosign keyless signing from the protected CI job with its short-lived
GitHub Actions OIDC identity. The job needs `id-token: write` and the
registry's narrowly scoped push permission; signing must not use a long-lived
private key or token stored in the repository. Restrict signing to the
protected release environment and reviewed release ref, with required
reviewers/approval and branch protections. Configure the expected certificate
identity (the exact workflow identity) and OIDC issuer as release-policy
values. Do not infer the allowed identity from an untrusted signature.

After all build, test, scan, and provenance checks pass, sign the immutable
digest and verify the resulting signature against the approved identity and
issuer:

```bash
cosign sign --yes "${image_ref}"
cosign verify \
  --certificate-identity "${EXPECTED_SIGNING_IDENTITY}" \
  --certificate-oidc-issuer "${EXPECTED_OIDC_ISSUER}" \
  "${image_ref}"
```

If policy requires signed in-toto attestations, attach the approved
provenance/SBOM predicates with `cosign attest`, then verify them with
`cosign verify-attestation` using the required predicate type, identity, and
issuer. Record verifier output and confirm each verified statement's subject
is the same digest. An unsigned BuildKit attestation is not a verified
signature. Deployment must consume only the verified
`registry/repository@sha256:...` reference after explicit release approval.

## Known blockers from the local preparation

The local candidate and reports were produced from a dirty worktree; they do
not prove clean-commit provenance and are not release artifacts. The candidate
was not signed, published, or production-approved. The build also logged
non-fatal HTTP 401 Maven metadata warnings for two private feeds. Protected CI
must establish that required dependencies are available from approved
repositories and fail clearly if resolution is incomplete. The selected base
image signatures were not cryptographically verified; apply the organization's
base-image authenticity policy or record an explicit risk disposition. Re-run
the scan and isolation tests on the exact protected-CI digest before release.
