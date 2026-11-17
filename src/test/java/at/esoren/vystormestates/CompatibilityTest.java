package at.esoren.vystormestates;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import Vystorm.vystorm_core.compat.ServerCompat;
import Vystorm.vystorm_core.compat.dialog.DialogInterface;
import Vystorm.vystorm_core.singeltons.DialogSingelton;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.junit.jupiter.api.Test;

class CompatibilityTest {
    @Test void detectsDialogSupportAndSelectsCoreFallback() {
        boolean legacy = Boolean.getBoolean("estates.legacyTest");
        assertEquals(!legacy, ServerCompat.hasDialogs());
        DialogInterface dialogs = DialogSingelton.getInstance();
        String name = dialogs.getClass().getSimpleName();
        assertTrue(name.equals(legacy ? "LegacyDialogs" : "DefaultDialogHandler") || name.equals("ScreenDialogs"), name); // Core 0.60 selects ScreenDialogs
    }

    @Test void missingFeatureIsNotDetected() {
        assertFalse(ServerCompat.hasClass("io.papermc.paper.estates.NonexistentFeature"));
        assertTrue(ServerCompat.hasClass("org.bukkit.entity.Player"));
    }

    @Test void plotMenuStillBlocksDraggingOnBothApis() {
        Inventory inventory = mock(Inventory.class);
        when(inventory.getHolder()).thenReturn(mock(PlotMenu.class));
        InventoryDragEvent event = mock(InventoryDragEvent.class);
        when(event.getInventory()).thenReturn(inventory);
        new PlotMenu.Clicks(null).onDrag(event);
        verify(event).setCancelled(true);
    }

    @Test void marketMenuStillBlocksDraggingOnBothApis() {
        Inventory inventory = mock(Inventory.class);
        when(inventory.getHolder()).thenReturn(mock(MarketMenu.class));
        InventoryDragEvent event = mock(InventoryDragEvent.class);
        when(event.getInventory()).thenReturn(inventory);
        new MarketMenu.Clicks(null).onDrag(event);
        verify(event).setCancelled(true);
    }
}
