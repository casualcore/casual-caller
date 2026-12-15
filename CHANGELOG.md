# Changelog
This is the changelog for *casual caller* and all changes are listed in this document.

## [3.5.2] - 2026-12-15

### feat: use casual-java 3.8.7 ([#63](https://github.com/casualcore/casual-caller/issues/63))
Version bump of casual-java to 3.8.7

## [3.5.1] - 2026-12-02

### fix: addObserver call should be transactionless ([#62](https://github.com/casualcore/casual-caller/issues/62))
Ensure connection observer registration never enlists XA resources into
an active caller transaction.

`ConnectionFactoryEntryStore` is an `@ApplicationScoped` bean whose
`@PostConstruct initialize()` runs lazily on first use in both Weld
(WildFly) and ArC (Quarkus).

If the first transactional call arrives before the validation timer
fires, `initialize()` executes inside the caller's active JTA
transaction and calls `ConnectionObserverHandler.addObserver()` for
every configured normal pool and connected reverse-inbound instance.

Previously, `ConnectionObserverHandler` called
`getConnectionFactory().getConnection()` directly without suspending
the transaction, enlisting every discovered resource manager into the
caller's transaction.

When two or more distinct resource managers existed, any resource
manager that did not receive a subsequent `tpcall` had no subordinate
transaction and returned `XAER_INVAL` on `prepare()`, aborting the
transaction (`XA_RBROLLBACK`).

## [3.5.0] - 2026-11-18

### feat: jdk21 ([#61](https://github.com/casualcore/casual-caller/issues/61))
This change upgrades the minimum Java version from 17 to 21.
Applications using this release must run on Java 21 or later.

The change:

- Configures Java 21 source and target compatibility.
- Updates SonarQube analysis to Java 21.
- Upgrades the Gradle wrapper to 9.9.1.
- Upgrades Groovy, Spock, and Byte Buddy to Java 21-compatible versions.
- Updates the casual-jca dependency from 3.7.1 to 3.8.0
- Adjusts ConversationImplTest for compatibility with the upgraded
Groovy compiler.
- Bumps the casual-caller version to 3.5.0.

The complete build passes when Gradle is launched with both JDK 21 and
JDK 25.

## [3.4.4] - 2026-11-13

### fix: no blank discoveries ([#60](https://github.com/casualcore/casual-caller/issues/60))
Update cache repopulation to prevent empty discovery requests being sent
when there are no cached items (queues or services) in the cache.

## [3.4.3] - 2026-10-28

### fix: 3.4.3 no SNAPSHOT ([#59](https://github.com/casualcore/casual-caller/issues/59))
Version 3.4.3 - not a SNAPSHOT.

## [3.4.3-SNAPSHOT] - 2026-10-26

### feat: topology update change ([#58](https://github.com/casualcore/casual-caller/issues/58))
Changed topology update to now run on a single thread in the scheduler,
awaiting topology update messgaes.

Removed calls during tpcall/tpacall etc to attempt cache repopulation.

---------


## [3.4.2] - 2026-10-22

### feat: gradle upgrade ([#57](https://github.com/casualcore/casual-caller/issues/57))
Upgrade gradle to version 9.8.2. 

Primarily to reduce number of artifacts generated during publish due to
upcoming restrictions from maven central. Generated artifacts reduced
from 230 to 146.

## [3.4.1] - 2026-10-21

### fix: Topology update discovery ([#56](https://github.com/casualcore/casual-caller/issues/56))
Remove cache purge with repopulate.
Increase default delay for accumulating topology updates from 50ms to 1000ms.
(CASUAL_CALLER_TOPOLOGY_CHANGED_DELAY)
Reference Issue [#55](https://github.com/casualcore/casual-caller/issues/55)

## [3.4.0] - 2026-10-19

### feat: reverse outbound ([#54](https://github.com/casualcore/casual-caller/issues/54))
Reverse outbound pools act as virtual pools where every connected EIS
domain becomes an independently routable connection factory entry. This
change lets applications use reverse outbound services through the
existing casual-caller API; users only need to configure the reverse
pool.

The caller now:

- Keeps reverse pool base entries internal and never routes calls
through an unpinned base factory.
- Creates a domain-pinned virtual entry for every connected EIS domain.
- Discovers and caches services and queues separately for each domain.
- Adds, validates, and removes virtual entries as domains connect and
disconnect.
- Purges cached topology when a reverse domain disappears.
- Preserves priority failover, transaction stickiness, conversations,
and topology observers for reverse connections.

Connection acquisition and service invocation now have explicit retry
boundaries. If connection acquisition fails before enlistment, the
caller can try another factory while the transaction remains active.
After service invocation begins, the caller propagates failures without
enlisting another resource or retrying through another factory in the
same transaction. Sticky calls and conversations follow the same rule.

The cache and topology handling has also been updated for concurrent
validation, discovery, lookup, and removal:

- Service and queue caches use atomic concurrent-map operations.
- Cache values use immutable snapshots with value equality.
- Concurrent removal cannot overwrite a newer cache update.
- Topology updates for each domain are coalesced while discovery runs.
- An update received during discovery schedules exactly one follow-up
discovery.
- Failed scheduling and discovery leave the domain eligible for later
recovery.

This change depends on casual-jca 3.7.0 for reverse-pool identification,
connected domain IDs, and domain-pinned connection allocation.

## [3.3.3] - 2026-06-16

### feat: changes for quarkus extension ([#52](https://github.com/casualcore/casual-caller/issues/52))
Changes needed for quarkus extension:
CDI changes so that the extension can override the parts that it has to
be allowed to override.

Added changes for robustness:
If a call is exceptional, always check if the transaction is marked for
rollback.
If it is, there is no need to use another pool to make the call as
rollback is already in play.

## [3.3.2] - 2025-06-04

### chore: update maven central publishing ([#45](https://github.com/casualcore/casual-caller/issues/45))
Changes required for publishing to maven central after the sunsetting of
OSSRH.
https://central.sonatype.org/news/20250326_ossrh_sunset/

## [3.3.1] - 2025-03-31

### chore(changelog): initial auto tagging and changelog updating ([#44](https://github.com/casualcore/casual-caller/issues/44))
After this, all commits are required to follow:
https://www.conventionalcommits.org/en/v1.0.0/

The squash message that is created is the same as for the PR, you are
NOT allowed to change this.
Thus create a very good conventional commit message for the PR.
If you change it before squash merging, it will merge it but there is an
extra check that will fail and email that it failed - thus it would then
have to be reverted.


## [3.2.23] - 2024-12-09
### Feature/3.2/http routing ([#40](https://github.com/casualcore/casual-caller/issues/40))

Makes it possible to define http service mappings for which tpcall will issue a http call instead.
This is something that can be preferable in a cloud environment for non transactional calls.

## [3.2.22] - 2024-10-29
### NOP ctor needed for CDI ([#39](https://github.com/casualcore/casual-caller/issues/39))



## [3.2.21] - 2024-10-08
### Feature/3.2/java 17 sonar fixes ([#36](https://github.com/casualcore/casual-caller/issues/36))

Java 17 sonar fixes

## [3.2.20] - 2024-10-07
### Feature/3.2/execution sticky ([#35](https://github.com/casualcore/casual-caller/issues/35))

When sticky is being used, tp(a)calls in the same transaction will use the same execution.

This will help with traceability.

## [3.2.19] - 2024-09-05
### Bugfix/3.2/handle topology update ([#34](https://github.com/casualcore/casual-caller/issues/34))

Do not schedule any new domain discovery while one is already running
If we get an incoming topology update while domain discovery is running, make note of it and schedule it after the domain discovery has finished. Also keep the lock for not issuing new domain discoveries while a domain discovery is running.
This is so that we use as little resources as possible when handling topology updates.

## [3.2.18] - 2024-04-09
### Feature/3.2/sphinx docs ([#30](https://github.com/casualcore/casual-caller/issues/30))

Sphinx docs.
We get the markdown in a nice way and we also get a javadoc link.
When we add more markdown documents they will automatically be available to add to documentation.

## [3.2.17] - 2024-04-08
### Feature/3.2/timer service non overlapping ([#28](https://github.com/casualcore/casual-caller/issues/28))

* in case discovery takes longer time than the timeout duration, the timer task should not overlap
* sonar bump
* make sure that unit tests are always run and that code coverage is also measured

## [3.2.16] - 2023-11-21
### tpacall signature change due to handling TPNOREPLY correctly in casual-jca ([#27](https://github.com/casualcore/casual-caller/issues/27))

tpacall signature change due to handling TPNOREPLY correctly in casual jca

## [3.2.14] - 2023-09-04
### feature/3.2/handle topology updates

When being informed of a topology update for a domain we issue a new domain discovery, using the known world, for that domain.

## [3.2.13] - 2023-08-29
### fixing sticky and failover

Fixing issues where calls fail when a sticky is present and an attempt to use another pool is made (because the stickied pool does not handle the requested service for instance. There was also a time window between picking a sticky pool and actually calling the pool and then setting it as sticky where multiple asynchronous calls in the same transaction could try to set the sticky (setting sticky when already set not allowed)

## [3.2.10] - 2023-06-13
### feature/3.2/handle domain disconnect exception ([#11](https://github.com/casualcore/casual-caller/issues/11))

* handle domain disconnect exeception ([#10](https://github.com/casualcore/casual-caller/issues/10))

This feature goes along with version 2.2.22 of casual-jca.

* A connection can throw DomainDisconnectedException and we handle it exactly the same way as we currently handle ResourceExceptions during tp(a)call.

* Removed data structure not really used, spoke to Tobias and he thinks it is a remnant of something

## [3.2.9] - 2023-05-24
### bugfixes/queue-cache-and-better-logging-on-validation-failure

* check if queue cache is empty
* log stack trace if validation fails
* guard against usage of Arrays.asList

## [3.2.8] - 2023-04-11
### need publishing section for ear ([#1](https://github.com/casualcore/casual-caller/issues/1))

Application needs ear publishing section

## [3.2.7] - 2023-04-05
### Jakarta EE



## [2.2.34] - 2024-10-10
### Feature/2.2/execution sticky ([#35](https://github.com/casualcore/casual-caller/issues/35)) ([#38](https://github.com/casualcore/casual-caller/issues/38))

When sticky is being used, tp(a)calls in the same transaction will use the same execution.

This will help with traceability.

## [2.2.19] - 2024-09-02
### Bugfix/2.2/handle topology update

Do not schedule any new domain discovery while one is already running
If we get an incoming topology update while domain discovery is running, make note of it and schedule it after the domain discovery has finished. Also keep the lock for not issuing new domain discoveries while a domain discovery is running.
This is so that we use as little resources as possible when handling topology updates.

Issue [#32](https://github.com/casualcore/casual-caller/issues/32)

## [2.2.18] - 2024-04-08
### Feature/2.2/timer service non overlapping ([#29](https://github.com/casualcore/casual-caller/issues/29))

* in case discovery takes longer time than the timeout duration, the timer task should not overlap
* sonar bump
* make sure that unit tests are always run and that code coverage is also measured
* spock bump
* latest sonar version that can be used with java 8 binaries

## [2.2.17] - 2023-11-20
### buggfix/2.2/tpacall tpnoreply signature change

tpacall signature change due to handling TPNOREPLY correctly in casual-jca

## [2.2.16] - 2023-09-14
### bugfix/2.2/discoveries non transactional

Any discovery should always be non transactional.

## [2.2.15] - 2023-09-04
### use the right import



## [2.2.14] - 2023-09-04
### Feature/2.2/handle topology updates

When being informed of a topology update for a domain we issue a new domain discovery, using the known world, for that domain.

## [2.2.13] - 2023-08-28
### fixing sticky and failover

Fixing issues where calls fail when a sticky is present and an attempt to use another pool is made (because the stickied pool does not handle the requested service for instance. There was also a time window between picking a sticky pool and actually calling the pool and then setting it as sticky where multiple asynchronous calls in the same transaction could try to set the sticky (setting sticky when already set not allowed)

## [2.2.10] - 2023-06-12
### handle domain disconnect exeception ([#10](https://github.com/casualcore/casual-caller/issues/10))

This feature goes along with version 2.2.22 of casual-jca.

* A connection can throw DomainDisconnectedException and we handle it exactly the same way as we currently handle ResourceExceptions during tp(a)call.

* Removed data structure not really used, spoke to Tobias and he thinks it is a remnant of something

## [2.2.9] - 2023-05-24
### bugfixes/queue-cache-and-better-logging-on-validation-failure

* check if queue cache is empty
* log stack trace if validation fails
* guard against usage of Arrays.asList

## [2.2.8] - 2023-04-11
### need publishing section for ear ([#2](https://github.com/casualcore/casual-caller/issues/2))

Application needs ear publishing section

## [2.2.7] - 2023-04-03
### initial



