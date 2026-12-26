package at.esoren.vystormestates;

import static org.mockito.Mockito.*;

import Vystorm.vystorm_core.API;
import Vystorm.vystorm_core._uiMethods.autoGui.GuiInteface;
import Vystorm.vystorm_core.compat.CompatInterface;
import Vystorm.vystorm_core.panel.PanelsInterface;

/** A Core hub for tests without a server: its parts are Core's defaults, which delegate to the static classes. */
final class TestCore {
    private TestCore() {}

    static org.bukkit.plugin.java.JavaPlugin bindOwner(EstatesPlugin mode) {
        var owner = mock(org.bukkit.plugin.java.JavaPlugin.class);
        doReturn(owner).when(mode).owner();
        when(owner.getName()).thenReturn("VystormEstates");
        when(owner.isEnabled()).thenReturn(true);
        return owner;
    }

    static API api() {
        API core = mock(API.class);
        GuiInteface gui = mock(GuiInteface.class);
        when(gui.panels()).thenReturn(PanelsInterface.DEFAULT);
        when(core.compat()).thenReturn(new CompatInterface() {});
        when(core.gui()).thenReturn(gui);
        var data = mock(Vystorm.vystorm_core._coreMethods.dataStorage.DataStorageInterface.class);
        when(data.files()).thenReturn(Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface.DEFAULT);
        when(data.yaml()).thenReturn(Vystorm.vystorm_core.config.YamlFilesInterface.DEFAULT);
        when(core.data()).thenReturn(data);
        return core;
    }
}
