# DashAuctionhouse

Standalone fixed-price, player-to-player auction house inspired by survival economy servers. Version 0.1.0 is a development build, not a production-verified release.

## Features
- 54-slot browsing GUI with pages, categories, sorting, refresh and chat search.
- Listing, purchase and cancellation confirmation menus.
- My Listings and Collection Box for purchased, cancelled and expired listings and unpaid proceeds.
- Vault economy integration, including attempted offline seller payouts.
- Configurable listing duration, price bounds and listing limits.
- Preserves complete original ItemStacks. DashCore's timed-item metadata is recognized by default.
- Atomic YAML persistence, main-thread transaction processing, inventory movement cancellation and revalidation.

## Setup
1. Use Paper 1.21.11 or a compatible newer Paper version. Java 21 is the compile target; newer servers may require a newer Java runtime.
2. Install Vault and a compatible registered economy provider. Geyser/Floodgate are optional for Bedrock.
3. Build with `mvn clean verify` and install `target/DashAuctionhouse-0.1.0.jar` on a TEST server.
4. Restart. Verify the economy, menus, persistence and custom expiry on Java and Bedrock before deployment.

## Commands
- `/dashauctionhouse` (aliases `/ah`, `/auctionhouse`): browse.
- `/dashauctionhouse sell 1.5k`: list the held stack for $1,500 after confirmation.
- `/dashauctionhouse search diamond`: search by item or seller.
- `/dashauctionhouse mine`: manage active listings.
- `/dashauctionhouse claim`: collection box.
- `/dashauctionhouse admin`: ledger and unresolved transaction counts (admin permission).

DashCore also registers /ah. Do not run both auction systems in production until command ownership, economy compatibility and migration of existing listings are handled. This plugin does not import DashCore listings.

## Recovery and limitations
Vault, player inventories and the ledger are separate systems. There is no shared atomic transaction across them. The plugin writes pending intents before external mutations and never automatically retries an ambiguous pending operation after a crash. Affected records require staff reconciliation against economy and player data. Back up auctions.yml, player data and economy together; never restore just one component. Stop the server before manual reconciliation. Do not simply reset pending states without checking what was delivered or debited. YAML snapshots are synchronous and may not scale to very large markets. No multi-server sharing or live migration is provided. Validate compatibility, crash behavior and load performance before using real player items or money.

The configurable item-expiry keys are absolute Unix milliseconds stored as PDC LONG values. Expired timed items are voided rather than returned. Ordinary expired listings can be reclaimed.

The project includes price parser tests; full server integration and crash-injection tests remain outstanding.
