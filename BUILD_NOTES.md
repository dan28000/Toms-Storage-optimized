# Extended Drawers integration for the 26.2 branch

Base: commit 209e5f1 (26.2). Not based on 26.2-test. Full changes: drawers.patch, behaviour: README.md.

## Build
1. Install JDK 25 and point JAVA_HOME at it.
2. Unzip to a short path, for example C:\ts.
3. Fabric: open a terminal in the Fabric folder and run: gradlew.bat build (Linux: sh gradlew build)
4. The mod is Fabric/build/libs/toms_storage_fabric-26.2-2.11.4.jar (not the -sources one).
5. Run it with Minecraft 26.2, Fabric API and Extended Drawers 5.1.0+mc.26.2.

NeoForge: same command in the NeoForge folder. It has no drawer feature, but shares changed code.

## Status
Passed on a Fabric 26.2 test server: item ranking, moving, live inserting, overflow, locked, voiding and compacting drawers,
priorities, double counting, breaking a drawer during a transfer, machines left alone.

Not verified:
- The last edit (InventoryChangeTracker: lastVersion = -1) has not been compiled or run.
- NeoForge compiles, but has not been run.
- Running Fabric without Extended Drawers installed.
- Playing with a real client, several Inventory Connectors in one network, beacon links.
- Tick time: usually 0.1-0.2 ms per tick while scanning 9045 slots, but one run had a single 232 ms tick while another
  build was using the PC. Check with spark that it does not come back.
