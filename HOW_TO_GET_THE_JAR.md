# Getting the mod file (.jar)

I could not build the jar for you because the computer I work on cannot download Minecraft or Fabric.
Pick whichever of these is easier. Neither needs any programming.

## Option A - let GitHub build it (no Java needed)
1. Make a free account at github.com and click **New repository** (any name, set it to Private if you like).
2. Click **uploading an existing file**, drag in **everything inside this folder** (including the hidden `.github` folder),
   and press **Commit changes**. (If your computer hides the `.github` folder, use GitHub Desktop or the
   `git` command line instead, or use Option B.)
3. Open the **Actions** tab. A run called **build** starts by itself and takes a few minutes. You can also press
   **Run workflow** there.
4. When it shows a green tick, open it and download **handset-mod-jar** at the bottom. Unzip it: that is your mod.
5. If it shows a red cross, open the run, copy the red error text and send it to me. Most likely it is one of the
   small things listed in `docs/API_NOTES.md`, and I can fix it.

## Option B - build it on your own computer
1. Install **Java 25** from https://adoptium.net .
2. Windows: double-click `build.bat`. Mac/Linux: run `./build.sh` in a terminal.
3. Your mod appears in the new `dist` folder.

## Then, either way
Put the jar in your Minecraft `mods` folder together with **Fabric API for 26.2** (get it on Modrinth or CurseForge) and
start the game with the Fabric loader.

## Using it
Start a world or join any server and press **P**. There is no item to find.
