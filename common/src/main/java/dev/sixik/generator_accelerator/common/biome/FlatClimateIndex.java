package dev.sixik.generator_accelerator.common.biome;

import com.mojang.datafixers.util.Pair;
import net.minecraft.world.level.biome.Climate;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * High-performance spatial index for Minecraft climate parameter lookup.
 * Implements a thread-local, warm-started flat R-tree optimized for 7-dimensional
 * climate parameter queries (temperature, humidity, continentalness, erosion, depth,
 * weirdness, and an unused 7th dimension).
 */
public class FlatClimateIndex<T> {
    private static final int PARAMS = 7;
    private static final int BYTES_PER_NODE = PARAMS * 2;
    private static final int QUERY_DIMENSION_MASK = 0x3F;

    // Read-only shared data
    private final long[] bounds;
    private final int[] structure; // [offset, count]
    private final int[] nodeOffsets;
    private final int[] nodeChildCounts;
    private final Object[] values;
    private final int rootIndex;
    private final int[] leafNodeIndices;
    private final int[] leafValueIndices;
    private final int singleLeafValueIndex;
    private final int activeDimensionMask;
    private final long[] offsetDistances;
    private final boolean hasOffsetDistances;
    private final boolean linearSearch;

    private static final int LINEAR_SEARCH_THRESHOLD =
            Integer.getInteger("ga.climate.linearSearchThreshold", 0);
    private static final boolean SECOND_WARM_START =
            Boolean.parseBoolean(System.getProperty("ga.climate.secondWarmStart", "true"));
    private static final boolean SORT_CHILDREN_BY_DISTANCE =
            Boolean.parseBoolean(System.getProperty("ga.climate.sortChildrenByDistance", "true"));

    /**
     * Thread-local search context to eliminate allocation overhead.
     * Contains reusable buffers for DFS traversal stack.
     */
    static final class SearchContext {
        final int[] stack = new int[256]; // Depth is usually < 10, 256 is safe
        final long[] stackDistances = new long[256];
        final long[] childDistances = new long[6];
        final int[] childIndices = new int[6];
        int lastLeafNodeIndex = -1; // "Warm start" hint
        int lastValueIndex = -1;
        int previousLeafNodeIndex = -1;
        int previousValueIndex = -1;
        long lastT;
        long lastH;
        long lastC;
        long lastE;
        long lastD;
        long lastW;
    }

    private final ThreadLocal<SearchContext> ctx = ThreadLocal.withInitial(SearchContext::new);

    public FlatClimateIndex(List<Pair<Climate.ParameterPoint, T>> entries) {
        if (entries.isEmpty())
            throw new IllegalArgumentException("Empty list");

        final Climate.RTree<T> vanillaTree = Climate.RTree.create(entries);
        final int estimatedSize = entries.size() * 2;

        final TempStorage storage = new TempStorage(estimatedSize);
        this.rootIndex = flatten(vanillaTree.root, storage);

        this.bounds = Arrays.copyOf(storage.bounds, storage.cursor * BYTES_PER_NODE);
        this.structure = Arrays.copyOf(storage.structure, storage.cursor * 2);
        this.nodeOffsets = collectNodeOffsets(storage.cursor);
        this.nodeChildCounts = collectNodeChildCounts(storage.cursor);
        this.values = storage.values.toArray();
        this.activeDimensionMask = collectActiveDimensionMask(storage.cursor);
        this.offsetDistances = collectOffsetDistances(storage.cursor);
        this.hasOffsetDistances = (this.activeDimensionMask & (1 << 6)) != 0 && hasNonZero(this.offsetDistances);
        this.leafNodeIndices = collectLeafNodeIndices(storage.cursor);
        this.leafValueIndices = collectLeafValueIndices(this.leafNodeIndices);
        this.singleLeafValueIndex = this.leafValueIndices.length == 1 ? this.leafValueIndices[0] : -1;
        this.linearSearch = this.leafNodeIndices.length <= LINEAR_SEARCH_THRESHOLD;
    }

    public FlatClimateIndex(Climate.RTree<T> vanillaTree) {
        final TempStorage storage = new TempStorage(1024);
        this.rootIndex = flatten(vanillaTree.root, storage);

        this.bounds = Arrays.copyOf(storage.bounds, storage.cursor * BYTES_PER_NODE);
        this.structure = Arrays.copyOf(storage.structure, storage.cursor * 2);
        this.nodeOffsets = collectNodeOffsets(storage.cursor);
        this.nodeChildCounts = collectNodeChildCounts(storage.cursor);
        this.values = storage.values.toArray();
        this.activeDimensionMask = collectActiveDimensionMask(storage.cursor);
        this.offsetDistances = collectOffsetDistances(storage.cursor);
        this.hasOffsetDistances = (this.activeDimensionMask & (1 << 6)) != 0 && hasNonZero(this.offsetDistances);
        this.leafNodeIndices = collectLeafNodeIndices(storage.cursor);
        this.leafValueIndices = collectLeafValueIndices(this.leafNodeIndices);
        this.singleLeafValueIndex = this.leafValueIndices.length == 1 ? this.leafValueIndices[0] : -1;
        this.linearSearch = this.leafNodeIndices.length <= LINEAR_SEARCH_THRESHOLD;
    }

    public T search(final long[] array) {
        return search(array[0], array[1], array[2], array[3], array[4], array[5]);
    }

    public T search(
            final long t,
            final long h,
            final long c,
            final long e,
            final long d,
            final long w
    ) {
        return search(this.ctx.get(), t, h, c, e, d, w);
    }

    SearchContext createSearchContext() {
        return new SearchContext();
    }

    T search(
            final SearchContext s,
            final long t,
            final long h,
            final long c,
            final long e,
            final long d,
            final long w
    ) {
        if (this.singleLeafValueIndex >= 0) {
            return (T) values[this.singleLeafValueIndex];
        }
        if (s.lastValueIndex >= 0
                && s.lastT == t
                && s.lastH == h
                && s.lastC == c
                && s.lastE == e
                && s.lastD == d
                && s.lastW == w) {
            return (T) values[s.lastValueIndex];
        }

        if (linearSearch) {
            return searchLinear(s, t, h, c, e, d, w);
        }

        int bestLeafNodeIndex = -1;
        int bestLeafValueIndex = -1;
        long bestDist = Long.MAX_VALUE;

        if (s.lastLeafNodeIndex != -1) {
            bestLeafNodeIndex = s.lastLeafNodeIndex;
            bestDist = distance(bestLeafNodeIndex, t, h, c, e, d, w);
            bestLeafValueIndex = nodeOffsets[bestLeafNodeIndex];
            if (bestDist == 0L) {
                rememberLastResult(s, bestLeafNodeIndex, bestLeafValueIndex, t, h, c, e, d, w);
                return (T) values[bestLeafValueIndex];
            }
        }
        if (SECOND_WARM_START
                && s.previousLeafNodeIndex != -1
                && s.previousLeafNodeIndex != bestLeafNodeIndex) {
            int previousLeafNodeIndex = s.previousLeafNodeIndex;
            long previousDist = distance(previousLeafNodeIndex, t, h, c, e, d, w);
            if (previousDist < bestDist) {
                bestLeafNodeIndex = previousLeafNodeIndex;
                bestDist = previousDist;
                bestLeafValueIndex = s.previousValueIndex >= 0
                        ? s.previousValueIndex
                        : nodeOffsets[previousLeafNodeIndex];
                if (bestDist == 0L) {
                    rememberLastResult(s, bestLeafNodeIndex, bestLeafValueIndex, t, h, c, e, d, w);
                    return (T) values[bestLeafValueIndex];
                }
            }
        }

        final int[] stack = s.stack;
        final long[] stackDistances = s.stackDistances;
        int sp = 0;
        long rootDistance = distanceCapped(rootIndex, t, h, c, e, d, w, bestDist);
        if (rootDistance >= bestDist && bestLeafValueIndex >= 0) {
            rememberLastResult(s, bestLeafNodeIndex, bestLeafValueIndex, t, h, c, e, d, w);
            return (T) values[bestLeafValueIndex];
        }
        stack[sp] = rootIndex;
        stackDistances[sp++] = rootDistance;

        final long[] childDists = s.childDistances;
        final int[] childIdxs = s.childIndices;
        final boolean fullQueryDimensions = (this.activeDimensionMask & QUERY_DIMENSION_MASK) == QUERY_DIMENSION_MASK;

        while (sp > 0) {
            --sp;
            int nodeIdx = stack[sp];
            long nodeDistance = stackDistances[sp];

            if (nodeDistance >= bestDist) {
                continue;
            }

            final int offset = nodeOffsets[nodeIdx];
            final int childCount = nodeChildCounts[nodeIdx];

            if (childCount == 0) {
                if (nodeDistance < bestDist) {
                    bestDist = nodeDistance;
                    bestLeafNodeIndex = nodeIdx;
                    bestLeafValueIndex = offset;
                    if (bestDist == 0L) {
                        rememberLastResult(s, bestLeafNodeIndex, bestLeafValueIndex, t, h, c, e, d, w);
                        return (T) values[bestLeafValueIndex];
                    }
                }
            } else {
                int validChildren = 0;

                for (int i = 0; i < childCount; i++) {
                    final int childNodeIdx = offset + i;
                    final long dist = fullQueryDimensions
                            ? distanceCappedFull(childNodeIdx, t, h, c, e, d, w, bestDist)
                            : distanceMaskedCapped(childNodeIdx, t, h, c, e, d, w, bestDist);

                    if (dist < bestDist) {
                        childDists[validChildren] = dist;
                        childIdxs[validChildren] = childNodeIdx;
                        validChildren++;
                    }
                }

                if (validChildren == 0) continue;
                if (validChildren == 1) {
                    stack[sp] = childIdxs[0];
                    stackDistances[sp++] = childDists[0];
                    continue;
                }
                if (validChildren == 2) {
                    long firstDist = childDists[0];
                    long secondDist = childDists[1];
                    if (firstDist < secondDist) {
                        stack[sp] = childIdxs[1];
                        stackDistances[sp++] = secondDist;
                        stack[sp] = childIdxs[0];
                        stackDistances[sp++] = firstDist;
                    } else {
                        stack[sp] = childIdxs[0];
                        stackDistances[sp++] = firstDist;
                        stack[sp] = childIdxs[1];
                        stackDistances[sp++] = secondDist;
                    }
                    continue;
                }

                if (SORT_CHILDREN_BY_DISTANCE) {
                    for (int i = 1; i < validChildren; i++) {
                        long dist = childDists[i];
                        int idx = childIdxs[i];
                        int j = i - 1;
                        while (j >= 0 && childDists[j] > dist) {
                            childDists[j + 1] = childDists[j];
                            childIdxs[j + 1] = childIdxs[j];
                            j--;
                        }
                        childDists[j + 1] = dist;
                        childIdxs[j + 1] = idx;
                    }
                    for (int i = validChildren - 1; i >= 0; i--) {
                        stack[sp] = childIdxs[i];
                        stackDistances[sp++] = childDists[i];
                    }
                } else {
                    int nearest = 0;
                    long nearestDist = childDists[0];
                    for (int i = 1; i < validChildren; i++) {
                        long dist = childDists[i];
                        if (dist < nearestDist) {
                            nearest = i;
                            nearestDist = dist;
                        }
                    }
                    for (int i = 0; i < validChildren; i++) {
                        if (i != nearest) {
                            stack[sp] = childIdxs[i];
                            stackDistances[sp++] = childDists[i];
                        }
                    }
                    stack[sp] = childIdxs[nearest];
                    stackDistances[sp++] = nearestDist;
                }
            }
        }

        rememberLastResult(s, bestLeafNodeIndex, bestLeafValueIndex, t, h, c, e, d, w);
        return (T) values[bestLeafValueIndex];
    }

    private T searchLinear(
            SearchContext s,
            long t,
            long h,
            long c,
            long e,
            long d,
            long w
    ) {
        int bestLeafNodeIndex = s.lastLeafNodeIndex;
        int bestLeafValueIndex = -1;
        long bestDist = Long.MAX_VALUE;
        if (bestLeafNodeIndex != -1) {
            bestDist = distance(bestLeafNodeIndex, t, h, c, e, d, w);
            bestLeafValueIndex = nodeOffsets[bestLeafNodeIndex];
            if (bestDist == 0L) {
                rememberLastResult(s, bestLeafNodeIndex, bestLeafValueIndex, t, h, c, e, d, w);
                return (T) values[bestLeafValueIndex];
            }
        }
        int previousLeafNodeIndex = SECOND_WARM_START ? s.previousLeafNodeIndex : -1;
        if (previousLeafNodeIndex != -1 && previousLeafNodeIndex != bestLeafNodeIndex) {
            long previousDist = distance(previousLeafNodeIndex, t, h, c, e, d, w);
            if (previousDist < bestDist) {
                bestDist = previousDist;
                bestLeafNodeIndex = previousLeafNodeIndex;
                bestLeafValueIndex = s.previousValueIndex >= 0
                        ? s.previousValueIndex
                        : nodeOffsets[previousLeafNodeIndex];
                if (bestDist == 0L) {
                    rememberLastResult(s, bestLeafNodeIndex, bestLeafValueIndex, t, h, c, e, d, w);
                    return (T) values[bestLeafValueIndex];
                }
            }
        }

        int[] leaves = this.leafNodeIndices;
        int[] leafValues = this.leafValueIndices;
        for (int i = 0; i < leaves.length; i++) {
            int leaf = leaves[i];
            if (leaf == s.lastLeafNodeIndex || leaf == previousLeafNodeIndex) {
                continue;
            }
            long dist = distance(leaf, t, h, c, e, d, w);
            if (dist < bestDist) {
                bestDist = dist;
                bestLeafNodeIndex = leaf;
                bestLeafValueIndex = leafValues[i];
                if (bestDist == 0L) {
                    rememberLastResult(s, bestLeafNodeIndex, bestLeafValueIndex, t, h, c, e, d, w);
                    return (T) values[bestLeafValueIndex];
                }
            }
        }

        rememberLastResult(s, bestLeafNodeIndex, bestLeafValueIndex, t, h, c, e, d, w);
        return (T) values[bestLeafValueIndex];
    }

    private static void rememberLastResult(
            SearchContext s,
            int leafNodeIndex,
            int valueIndex,
            long t,
            long h,
            long c,
            long e,
            long d,
            long w
    ) {
        if (leafNodeIndex >= 0 && s.lastLeafNodeIndex != leafNodeIndex) {
            if (s.lastLeafNodeIndex >= 0 && s.lastValueIndex >= 0) {
                s.previousLeafNodeIndex = s.lastLeafNodeIndex;
                s.previousValueIndex = s.lastValueIndex;
            }
            s.lastLeafNodeIndex = leafNodeIndex;
        }
        s.lastValueIndex = valueIndex;
        s.lastT = t;
        s.lastH = h;
        s.lastC = c;
        s.lastE = e;
        s.lastD = d;
        s.lastW = w;
    }

    /**
     * Computes squared distance from value to [min, max] interval without branches.
     */
    private long distance(int nodeIdx, long t, long h, long c, long e, long d, long w) {
        if ((this.activeDimensionMask & QUERY_DIMENSION_MASK) != QUERY_DIMENSION_MASK) {
            return distanceMasked(nodeIdx, t, h, c, e, d, w);
        }
        int base = nodeIdx * BYTES_PER_NODE;
        long dist = 0L;
        dist += bDist(bounds[base], bounds[base + 1], t);
        dist += bDist(bounds[base + 2], bounds[base + 3], h);
        dist += bDist(bounds[base + 4], bounds[base + 5], c);
        dist += bDist(bounds[base + 6], bounds[base + 7], e);
        dist += bDist(bounds[base + 8], bounds[base + 9], d);
        dist += bDist(bounds[base + 10], bounds[base + 11], w);
        if (hasOffsetDistances) {
            dist += offsetDistances[nodeIdx];
        }
        return dist;
    }

    private long distanceCapped(int nodeIdx, long t, long h, long c, long e, long d, long w, long cap) {
        if ((this.activeDimensionMask & QUERY_DIMENSION_MASK) != QUERY_DIMENSION_MASK) {
            return distanceMaskedCapped(nodeIdx, t, h, c, e, d, w, cap);
        }
        return distanceCappedFull(nodeIdx, t, h, c, e, d, w, cap);
    }

    private long distanceCappedFull(int nodeIdx, long t, long h, long c, long e, long d, long w, long cap) {
        int base = nodeIdx * BYTES_PER_NODE;
        long dist = 0L;
        dist += bDist(bounds[base], bounds[base + 1], t);
        if (dist >= cap) return cap;
        dist += bDist(bounds[base + 2], bounds[base + 3], h);
        if (dist >= cap) return cap;
        dist += bDist(bounds[base + 4], bounds[base + 5], c);
        if (dist >= cap) return cap;
        dist += bDist(bounds[base + 6], bounds[base + 7], e);
        if (dist >= cap) return cap;
        dist += bDist(bounds[base + 8], bounds[base + 9], d);
        if (dist >= cap) return cap;
        dist += bDist(bounds[base + 10], bounds[base + 11], w);
        if (hasOffsetDistances) {
            dist += offsetDistances[nodeIdx];
        }
        return dist >= cap ? cap : dist;
    }

    private long distanceMasked(int nodeIdx, long t, long h, long c, long e, long d, long w) {
        int base = nodeIdx * BYTES_PER_NODE;
        int mask = this.activeDimensionMask;
        long dist = 0L;
        if ((mask & 1) != 0) dist += bDist(bounds[base], bounds[base + 1], t);
        if ((mask & 2) != 0) dist += bDist(bounds[base + 2], bounds[base + 3], h);
        if ((mask & 4) != 0) dist += bDist(bounds[base + 4], bounds[base + 5], c);
        if ((mask & 8) != 0) dist += bDist(bounds[base + 6], bounds[base + 7], e);
        if ((mask & 16) != 0) dist += bDist(bounds[base + 8], bounds[base + 9], d);
        if ((mask & 32) != 0) dist += bDist(bounds[base + 10], bounds[base + 11], w);
        if (hasOffsetDistances) {
            dist += offsetDistances[nodeIdx];
        }
        return dist;
    }

    private long distanceMaskedCapped(int nodeIdx, long t, long h, long c, long e, long d, long w, long cap) {
        int base = nodeIdx * BYTES_PER_NODE;
        int mask = this.activeDimensionMask;
        long dist = 0L;
        if ((mask & 1) != 0) {
            dist += bDist(bounds[base], bounds[base + 1], t);
            if (dist >= cap) return cap;
        }
        if ((mask & 2) != 0) {
            dist += bDist(bounds[base + 2], bounds[base + 3], h);
            if (dist >= cap) return cap;
        }
        if ((mask & 4) != 0) {
            dist += bDist(bounds[base + 4], bounds[base + 5], c);
            if (dist >= cap) return cap;
        }
        if ((mask & 8) != 0) {
            dist += bDist(bounds[base + 6], bounds[base + 7], e);
            if (dist >= cap) return cap;
        }
        if ((mask & 16) != 0) {
            dist += bDist(bounds[base + 8], bounds[base + 9], d);
            if (dist >= cap) return cap;
        }
        if ((mask & 32) != 0) {
            dist += bDist(bounds[base + 10], bounds[base + 11], w);
            if (dist >= cap) return cap;
        }
        if (hasOffsetDistances) {
            dist += offsetDistances[nodeIdx];
        }
        return dist >= cap ? cap : dist;
    }

    /**
     * Square of distance to interval. <br>
     * logic: max(0, val - max) + max(0, min - val) using bit hacks
     */
    private static long bDist(long min, long max, long val) {
        long d1 = val - max;
        long d2 = min - val;
        long d = (d1 & ~(d1 >> 63)) + (d2 & ~(d2 >> 63));
        return d * d;
    }

    private int[] collectLeafNodeIndices(int nodeCount) {
        int count = 0;
        for (int i = 0; i < nodeCount; i++) {
            if (nodeChildCounts[i] == 0) {
                count++;
            }
        }
        int[] leaves = new int[count];
        int cursor = 0;
        for (int i = 0; i < nodeCount; i++) {
            if (nodeChildCounts[i] == 0) {
                leaves[cursor++] = i;
            }
        }
        return leaves;
    }

    private int[] collectNodeOffsets(int nodeCount) {
        int[] offsets = new int[nodeCount];
        for (int i = 0; i < nodeCount; i++) {
            offsets[i] = structure[i * 2];
        }
        return offsets;
    }

    private int[] collectNodeChildCounts(int nodeCount) {
        int[] counts = new int[nodeCount];
        for (int i = 0; i < nodeCount; i++) {
            counts[i] = structure[i * 2 + 1];
        }
        return counts;
    }

    private long[] collectOffsetDistances(int nodeCount) {
        long[] distances = new long[nodeCount];
        for (int i = 0; i < nodeCount; i++) {
            int base = i * BYTES_PER_NODE;
            distances[i] = bDist(bounds[base + 12], bounds[base + 13], 0);
        }
        return distances;
    }

    private int collectActiveDimensionMask(int nodeCount) {
        int mask = 0;
        for (int dimension = 0; dimension < PARAMS; dimension++) {
            if (dimensionVaries(nodeCount, dimension)) {
                mask |= 1 << dimension;
            }
        }
        return mask;
    }

    private boolean dimensionVaries(int nodeCount, int dimension) {
        int offset = dimension * 2;
        long min = bounds[offset];
        long max = bounds[offset + 1];
        for (int node = 1; node < nodeCount; node++) {
            int base = node * BYTES_PER_NODE + offset;
            if (bounds[base] != min || bounds[base + 1] != max) {
                return true;
            }
        }
        return false;
    }

    private int[] collectLeafValueIndices(int[] leaves) {
        int[] valueIndices = new int[leaves.length];
        for (int i = 0; i < leaves.length; i++) {
            valueIndices[i] = nodeOffsets[leaves[i]];
        }
        return valueIndices;
    }

    private static boolean hasNonZero(long[] values) {
        for (long value : values) {
            if (value != 0L) {
                return true;
            }
        }
        return false;
    }

    private int flatten(Climate.RTree.Node<T> node, TempStorage storage) {
        final int index = storage.allocate();

        final Climate.Parameter[] params = node.parameterSpace;

        final int base = index * BYTES_PER_NODE;
        for (int i = 0; i < PARAMS; i++) {
            storage.bounds[base + i * 2] = params[i].min();
            storage.bounds[base + i * 2 + 1] = params[i].max();
        }

        if (node instanceof Climate.RTree.Leaf) {
            storage.structure[index * 2 + 1] = 0; // leaf flag
            storage.values.add(((Climate.RTree.Leaf<T>) node).value);
            storage.structure[index * 2] = storage.values.size() - 1;
        } else {
            final Climate.RTree.SubTree<T> sub = (Climate.RTree.SubTree<T>) node;
            final Climate.RTree.Node<T>[] children = sub.children;

            storage.structure[index * 2 + 1] = children.length;

            final int childrenStart = storage.cursor;
            storage.cursor += children.length;
            storage.checkResize();

            storage.structure[index * 2] = childrenStart;

            for (int i = 0; i < children.length; i++) {
                flattenAt(children[i], storage, childrenStart + i);
            }
        }
        return index;
    }

    private void flattenAt(Climate.RTree.Node<T> node, TempStorage storage, int index) {
        final Climate.Parameter[] params = node.parameterSpace;
        final int base = index * BYTES_PER_NODE;
        for (int i = 0; i < PARAMS; i++) {
            storage.bounds[base + i * 2] = params[i].min();
            storage.bounds[base + i * 2 + 1] = params[i].max();
        }

        if (node instanceof Climate.RTree.Leaf) {
            storage.structure[index * 2 + 1] = 0;
            storage.values.add(((Climate.RTree.Leaf<T>) node).value);
            storage.structure[index * 2] = storage.values.size() - 1;
        } else {
            final Climate.RTree.SubTree<T> sub = (Climate.RTree.SubTree<T>) node;
            final Climate.RTree.Node<T>[] children = sub.children;

            storage.structure[index * 2 + 1] = children.length;
            final int childrenStart = storage.cursor;
            storage.cursor += children.length;
            storage.checkResize();

            storage.structure[index * 2] = childrenStart;
            for (int i = 0; i < children.length; i++) {
                flattenAt(children[i], storage, childrenStart + i);
            }
        }
    }

    private static class TempStorage {
        long[] bounds;
        int[] structure;
        final List<Object> values = new ArrayList<>();
        int cursor = 0;

        TempStorage(int size) {
            this.bounds = new long[size * BYTES_PER_NODE];
            this.structure = new int[size * 2];
        }

        int allocate() {
            int i = cursor++;
            checkResize();
            return i;
        }

        void checkResize() {
            if (cursor * 2 >= structure.length) {
                bounds = Arrays.copyOf(bounds, bounds.length * 2);
                structure = Arrays.copyOf(structure, structure.length * 2);
            }
        }
    }
}