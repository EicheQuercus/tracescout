package dev.tracescout;

import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Immutable copy of one chunk's block data plus everything the deep-scan core needs, built on the
 * main thread so the off-thread deep scanner never touches a live {@code ClientLevel},
 * {@code LevelChunk}, or {@code Config}. It carries detached section views (or a flat
 * fallback), the pre-stored neighbor border the ShapeSolver needs, and an immutable reference to
 * the current block-table map.
 */
final class ChunkSnapshot {
	/** Per-section interest bits, precomputed on the main thread (a section's {@code maybeHas} flags). */
	static final int FLAG_PORTAL = 1, FLAG_MARKER = 2, FLAG_BUILT = 4, FLAG_CROP = 8, FLAG_EMITTER = 16;
	static final int FLAG_ICE = 32, FLAG_STONE = 64, FLAG_DEEPSLATE = 128, FLAG_ORE = 256, FLAG_AIR_LADDER = 512;
	static final int FLAG_ANCHOR = 1024;

	final long key;
	final int chunkX, chunkZ;
	final int minY, maxY, minSectionY;
	final int resetGen;
	/** Main-thread tickCount when the snapshot was taken, so block edits arriving in flight are not overwritten. */
	final int startTick;
	final long now;
	final boolean neighboursLoaded;
	/** Strip range {lo, hi, primeLo, primeHi}, precomputed for the dimension. */
	final int stripLo, stripHi, stripPlo, stripPhi;
	/** Indexed like {@code chunk.getSections()} (index 0 = section at {@code minSectionY}). */
	final SectionData[] sections;
	/**
	 * Pre-stored neighbor border for the ShapeSolver as block classes: [layer][x+PAD][z+PAD]. The central 16x16 is
	 * left as {@code 0} (read from the chunk by the core). Null when no shape pass is due for this chunk.
	 */
	final byte[][][] border;
	/** Immutable reference to the current block-table map (swapped, never cleared, on rebuild). */
	final java.util.Map<Block, BlockTables.BlockMeta> tables;
	// cfg-derived values captured so the worker never reads the live Config
	final boolean portalsOn, cropsOn, backfillOn, oreGapOn, overworld, nether;
	final double portalW, iceW, builtW, litW, roofW;
	final double stripW, stairW, shaftW, wideW, stripPrimeMult;
	final int builtMin, builtMinY, undergroundLightMaxY;
	final int stripMineMinLength, stairMinSteps, shaftMinHeight, wideMinLength, iceRunMin;
	final int slowFlags;
	final boolean slowReuse;

	ChunkSnapshot(long key, int chunkX, int chunkZ, int minY, int maxY, int minSectionY,
	              int resetGen, int startTick, long now, boolean neighboursLoaded, int[] strip, SectionData[] sections,
	              byte[][][] border, java.util.Map<Block, BlockTables.BlockMeta> tables,
	              boolean portalsOn, double portalW, double iceW, double builtW, double litW, double roofW,
	              double stripW, double stairW, double shaftW, double wideW, double stripPrimeMult,
	              boolean cropsOn, boolean backfillOn, boolean oreGapOn, int builtMin, int builtMinY,
	              int undergroundLightMaxY, int stripMineMinLength, int stairMinSteps, int shaftMinHeight,
	              int wideMinLength, int iceRunMin, boolean overworld, boolean nether, int slowFlags, boolean slowReuse) {
		this.key = key;
		this.chunkX = chunkX;
		this.chunkZ = chunkZ;
		this.minY = minY;
		this.maxY = maxY;
		this.minSectionY = minSectionY;
		this.resetGen = resetGen;
		this.startTick = startTick;
		this.now = now;
		this.neighboursLoaded = neighboursLoaded;
		this.stripLo = strip[0];
		this.stripHi = strip[1];
		this.stripPlo = strip[2];
		this.stripPhi = strip[3];
		this.sections = sections;
		this.border = border;
		this.tables = tables;
		this.portalsOn = portalsOn;
		this.portalW = portalW;
		this.iceW = iceW;
		this.builtW = builtW;
		this.litW = litW;
		this.roofW = roofW;
		this.stripW = stripW;
		this.stairW = stairW;
		this.shaftW = shaftW;
		this.wideW = wideW;
		this.stripPrimeMult = stripPrimeMult;
		this.cropsOn = cropsOn;
		this.backfillOn = backfillOn;
		this.oreGapOn = oreGapOn;
		this.builtMin = builtMin;
		this.builtMinY = builtMinY;
		this.undergroundLightMaxY = undergroundLightMaxY;
		this.stripMineMinLength = stripMineMinLength;
		this.stairMinSteps = stairMinSteps;
		this.shaftMinHeight = shaftMinHeight;
		this.wideMinLength = wideMinLength;
		this.iceRunMin = iceRunMin;
		this.overworld = overworld;
		this.nether = nether;
		this.slowFlags = slowFlags;
		this.slowReuse = slowReuse;
	}

	/** One section's block data: a detached view, or a flat array when no view was available. */
	static final class SectionData {
		final SectionReader.View view;
		final BlockState[] flat;
		final int flags;
		final boolean hasOnlyAir;

		SectionData(SectionReader.View view, BlockState[] flat, int flags, boolean hasOnlyAir) {
			this.view = view;
			this.flat = flat;
			this.flags = flags;
			this.hasOnlyAir = hasOnlyAir;
		}

		BlockState stateAt(int lx, int ly, int lz) {
			return view != null ? view.stateAt(lx, ly, lz) : flat[(ly << 8) | (lz << 4) | lx];
		}
	}
}
