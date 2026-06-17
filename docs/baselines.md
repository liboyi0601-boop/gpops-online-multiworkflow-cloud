# Baselines

## NOSF

The protected project baseline for online multi-workflow scheduling.  This is
the first main comparison method because it shares the original simulator,
arrival model, deadline accounting, and VM rental semantics.

## RMWS-style

`RmwsStyleSchedulingPolicy` is a source-compatible, paper-formula-inspired
online risk baseline.  It is not official RMWS code.  It is suitable for the
main clean comparison as a same-problem, source-compatible baseline when the
paper text states the reproduction boundary explicitly.

## ROSA-style and IC-PCPD2-style

The legacy project retained ROSA and IC-PCPD2 only as compiled bytecode.  This
clean repository does not ship legacy `.class` files.  Instead it provides
source-compatible adapters so the experiment pipeline remains reproducible.

These adapters are diagnostic and should not be claimed as official exact
reproductions.

They should not be used as the main evidence for a SOTA comparison table unless
the paper clearly labels them as diagnostic/source-compatible adapters.  The
default main clean experiment therefore excludes them; they can be re-enabled
with `--methods=NOSF,ROSA,IC-PCPD2,RMWS-style,GPOPS` for diagnostic checks.

## Recommended Claim Boundary

Main clean methods:

- `nosf-original`
- `rmws-style-source-compatible`
- `global-potential-42a-pareto-v1`

Diagnostic-only adapters:

- `rosa-original`
- `ic-pcpd2-original`

Do not state that ROSA or IC-PCPD2 are official reproductions from their
authors.  The repository contains source-compatible adapters only.
