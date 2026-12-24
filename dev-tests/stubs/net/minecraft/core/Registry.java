package net.minecraft.core;

import net.minecraft.resources.ResourceKey;
public interface Registry<T> { static <V,T extends V> T register(Registry<V> r, ResourceKey<V> k, T t){return t;} }
