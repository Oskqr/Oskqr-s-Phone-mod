package net.minecraft.core;

import java.util.Optional;
import net.minecraft.resources.ResourceKey;
public interface Holder<T> { Optional<ResourceKey<T>> unwrapKey(); interface Reference<T> extends Holder<T> { T value(); } }
