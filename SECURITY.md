# Security

## Reporting a problem

Please use **Report a vulnerability** on the Security tab of this repository. The report stays private until there is a fix. Do not open a public issue for it.

Say which version or commit you looked at, what you did, and what you could see or change that you should not have been able to. A script or a request that shows it helps most.

## What is covered

The latest release and the `dev` branch. The sandbox plays outside systems for tests and demonstrations; it is not meant to face a network, and a finding there counts only if it reaches one of the six services.

## Local secrets

`scripts/secrets.sh init` makes random passwords and a local certificate authority in `.local/secrets`, which git ignores. Nothing in this repository is a working credential.
