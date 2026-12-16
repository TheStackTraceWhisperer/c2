package catalyst.server.zone.spatial;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class SpatialGridTest {

  @Test
  @DisplayName("getNearbyEntities reflects 3x3 cell neighborhood across moves, removals, negative coordinates, and clear")
  void testNearbyEntitiesAcrossMovesAndRemovals() {
    SpatialGrid grid = new SpatialGrid();

    // Place two entities in cell (0, 0), one in adjacent cell (1, 0), and one far away in cell (4, 4)
    grid.updatePosition(1L, 10.0f, 10.0f);
    grid.updatePosition(2L, 15.0f, 15.0f);
    grid.updatePosition(3L, 60.0f, 10.0f);
    grid.updatePosition(4L, 210.0f, 210.0f);

    assertThat(grid.getNearbyEntities(10.0f, 10.0f)).containsExactlyInAnyOrder(1L, 2L, 3L);
    assertThat(grid.getNearbyEntities(210.0f, 210.0f)).containsExactly(4L);

    // Move entity 1 far away to cell (4, 4): disappears from origin neighborhood, appears near entity 4
    grid.updatePosition(1L, 210.0f, 210.0f);
    assertThat(grid.getNearbyEntities(10.0f, 10.0f)).containsExactlyInAnyOrder(2L, 3L);
    assertThat(grid.getNearbyEntities(210.0f, 210.0f)).containsExactlyInAnyOrder(1L, 4L);

    // Move entity 2 to cell (4, 4) and entity 3 out to (-60, -60) -> origin neighborhood becomes empty
    grid.updatePosition(2L, 215.0f, 215.0f);
    grid.updatePosition(3L, -60.0f, -60.0f);
    assertThat(grid.getNearbyEntities(10.0f, 10.0f)).isEmpty();
    assertThat(grid.getNearbyEntities(210.0f, 210.0f)).containsExactlyInAnyOrder(1L, 2L, 4L);
    assertThat(grid.getNearbyEntities(-60.0f, -60.0f)).containsExactly(3L);

    // Update within the same cell retains membership cleanly
    grid.updatePosition(2L, 220.0f, 220.0f);
    assertThat(grid.getNearbyEntities(210.0f, 210.0f)).containsExactlyInAnyOrder(1L, 2L, 4L);

    // Removing one entity leaves remaining cellmates intact; removing all empties the neighborhood
    grid.removeEntity(1L);
    assertThat(grid.getNearbyEntities(210.0f, 210.0f)).containsExactlyInAnyOrder(2L, 4L);

    grid.removeEntity(2L);
    grid.removeEntity(4L);
    grid.removeEntity(999L); // removing absent entity is a safe no-op
    assertThat(grid.getNearbyEntities(210.0f, 210.0f)).isEmpty();

    // clear() removes all remaining entities across all cells
    grid.clear();
    assertThat(grid.getNearbyEntities(-60.0f, -60.0f)).isEmpty();
  }
}
