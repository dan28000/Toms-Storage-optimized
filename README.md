## Tom's Simple Storage Mod
![Banner](https://raw.githubusercontent.com/tom5454/Toms-Storage/master/banner.png)
[![Downloads](https://cf.way2muchnoise.eu/full_378609_downloads.svg)](https://www.curseforge.com/minecraft/mc-mods/toms-storage) [![Supported versions](https://cf.way2muchnoise.eu/versions/378609.svg)](https://www.curseforge.com/minecraft/mc-mods/toms-storage) [![Downloads](https://cf.way2muchnoise.eu/full_396826_downloads.svg)](https://www.curseforge.com/minecraft/mc-mods/toms-storage-fabric) [![Supported versions](https://cf.way2muchnoise.eu/versions/396826.svg)](https://www.curseforge.com/minecraft/mc-mods/toms-storage-fabric) [![Modrinth Downloads](https://img.shields.io/modrinth/dt/XZNI4Cpy?color=30b27c&label=Modrinth%20Downloads&logo=modrinth)](https://modrinth.com/mod/XZNI4Cpy)  
[![Requires Fabric API](https://i.imgur.com/Ol1Tcf8.png)](https://www.curseforge.com/minecraft/mc-mods/fabric-api)  On Fabric [Indium](https://www.curseforge.com/minecraft/mc-mods/indium) is required if you have Sodium installed!  
Simple vanilla style storage mod.  
Features:  
- Storage & Crafting Terminal
- Inventory Connector
- Open Crate
- Wireless terminal
- Filtered connectors
- Inventory Hopper
- Extended Drawers integration (Fabric)

### Extended Drawers (Fabric)
Extended Drawers in a storage network are filled before other storage of the same priority:
- Inserted items go to a drawer that already holds them, everything else goes to the chests.
- Empty drawer slots are given to the most abundant items (more than 64) of the network, and those items are moved over from the chests. This starts about 4 seconds after adding a drawer.
- If all other storage is full, any item can start a new drawer slot.
- Items are moved between drawers when that stores more of them or frees up slots: the most abundant items get the largest slots (single, then double, then quad drawers), and an item that uses several slots fills the largest one first. An item that is in a drawer always keeps at least one slot. Can be turned off with the `reorganizeDrawers` config option.
- Locked, voiding, creative and compacting drawers are never reorganized, and empty locked, voiding and creative drawers never get an item assigned. Lock a drawer to reserve it.
- Items are only moved out of blocks in the `toms_storage:drawer_sources` block tag (chests, barrels and shulker boxes by default), so machines and hoppers keep their contents. Add modded storage to it with a datapack.
- An inventory with a higher priority than the drawers (Inventory Configurator) keeps its items.

Ways to connect drawers:
- Inventory Cable Connector on a drawer Access Point. One connector reaches the whole drawer network.
- Inventory Connector or Trims touching an Access Point or the drawers.
- Inventory Cable Connector directly on a single drawer.

Drawers that are reachable in more than one way are only counted once. Can be turned off with the `fillDrawersFirst` config option.

Terminals also work on create contraptions if [Create Contraption Terminals](https://www.curseforge.com/minecraft/mc-mods/create-contraption-terminals) is installed.  
![Terminals on a Train](https://cdn.modrinth.com/data/gOPAFzp0/images/3f9eaa8b5f8decb0d119381f933403e219236efc.png)  

Mod Spotlights:  
[![My Spotlight Video](https://img.youtube.com/vi/UoIi5q8kyo8/0.jpg)](https://www.youtube.com/watch?v=UoIi5q8kyo8)  
[![My Spotlight Video](https://img.youtube.com/vi/RwRKNhZ7uec/0.jpg)](https://www.youtube.com/watch?v=RwRKNhZ7uec)  
[![Rockit14's Spotlight Video](https://img.youtube.com/vi/nW5ElcWiC3c/0.jpg)](https://www.youtube.com/watch?v=nW5ElcWiC3c)
