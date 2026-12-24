package dev.handset.client;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.Identifier;

import java.awt.image.BufferedImage;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * A picture shown at a fixed size on screen. Frames are scaled to exactly that size before upload, so the
 * game never has to stretch them. Main thread only.
 */
final class ImageTexture {
	private static final AtomicInteger COUNTER = new AtomicInteger();

	final int w;
	final int h;
	private final Identifier id;
	private DynamicTexture texture;

	ImageTexture(int w, int h) {
		this.w = w;
		this.h = h;
		this.id = Identifier.fromNamespaceAndPath("handset", "dynamic/img_" + COUNTER.incrementAndGet());
	}

	boolean hasImage() {
		return texture != null;
	}

	void set(BufferedImage src) {
		BufferedImage scaled = src.getWidth() == w && src.getHeight() == h ? src : dev.handset.online.VideoCodec.scale(src, w, h);
		NativeImage image = new NativeImage(w, h, false);
		for (int y = 0; y < h; y++) {
			for (int x = 0; x < w; x++) image.setPixel(x, y, 0xFF000000 | scaled.getRGB(x, y));
		}
		DynamicTexture fresh = new DynamicTexture(() -> id.toString(), image);
		DynamicTexture old = texture;
		texture = fresh;
		Minecraft.getInstance().getTextureManager().register(id, fresh);
		if (old != null) old.close();
	}

	void draw(GuiGraphicsExtractor g, int x, int y) {
		if (texture == null) return;
		g.blit(RenderPipelines.GUI_TEXTURED, id, x, y, 0f, 0f, w, h, w, h);
	}

	void close() {
		if (texture != null) {
			texture.close();
			texture = null;
		}
	}
}
