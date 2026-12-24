package dev.handset.online;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageInputStream;
import javax.imageio.stream.MemoryCacheImageInputStream;
import javax.imageio.stream.MemoryCacheImageOutputStream;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Iterator;

/** JPEG helpers for video frames and photos. Decoding refuses images that claim to be huge. */
public final class VideoCodec {
	public static final int MAX_DIMENSION = 640;
	public static final int MAX_BYTES = 28_000; // keeps a photo inside the relay's message size limit

	private VideoCodec() {
	}

	public static BufferedImage scale(BufferedImage src, int w, int h) {
		BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
		Graphics2D g = out.createGraphics();
		g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
		g.drawImage(src, 0, 0, w, h, null);
		g.dispose();
		return out;
	}

	public static byte[] encode(BufferedImage img, float quality) throws IOException {
		BufferedImage rgb = img;
		if (img.getType() != BufferedImage.TYPE_INT_RGB) {
			rgb = new BufferedImage(img.getWidth(), img.getHeight(), BufferedImage.TYPE_INT_RGB);
			Graphics2D g = rgb.createGraphics();
			g.drawImage(img, 0, 0, null);
			g.dispose();
		}
		Iterator<ImageWriter> it = ImageIO.getImageWritersByFormatName("jpeg");
		if (!it.hasNext()) throw new IOException("no JPEG encoder available");
		ImageWriter writer = it.next();
		ImageWriteParam param = writer.getDefaultWriteParam();
		param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
		param.setCompressionQuality(quality);
		ByteArrayOutputStream bos = new ByteArrayOutputStream();
		try (MemoryCacheImageOutputStream ios = new MemoryCacheImageOutputStream(bos)) {
			writer.setOutput(ios);
			writer.write(null, new IIOImage(rgb, null, null), param);
		} finally {
			writer.dispose();
		}
		return bos.toByteArray();
	}

	/** Encodes at the highest quality that fits maxBytes, or returns null if even the lowest does not. */
	public static byte[] encodeToFit(BufferedImage img, int maxBytes) throws IOException {
		for (float q : new float[]{0.8f, 0.65f, 0.5f, 0.35f, 0.2f}) {
			byte[] b = encode(img, q);
			if (b.length <= maxBytes) return b;
		}
		return null;
	}

	/** Returns null if the data is not a sane JPEG. */
	public static BufferedImage decode(byte[] jpeg) {
		if (jpeg == null || jpeg.length < 4 || jpeg.length > 200_000 || (jpeg[0] & 0xFF) != 0xFF || (jpeg[1] & 0xFF) != 0xD8) return null;
		try (ImageInputStream in = new MemoryCacheImageInputStream(new ByteArrayInputStream(jpeg))) {
			Iterator<ImageReader> it = ImageIO.getImageReaders(in);
			if (!it.hasNext()) return null;
			ImageReader reader = it.next();
			try {
				reader.setInput(in, true, true);
				if (reader.getWidth(0) > MAX_DIMENSION || reader.getHeight(0) > MAX_DIMENSION || reader.getWidth(0) < 1 || reader.getHeight(0) < 1) return null;
				return reader.read(0);
			} finally {
				reader.dispose();
			}
		} catch (IOException | RuntimeException e) {
			return null;
		}
	}
}
