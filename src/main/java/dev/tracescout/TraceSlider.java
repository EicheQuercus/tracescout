package dev.tracescout;

import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

import java.util.function.DoubleConsumer;
import java.util.function.DoubleFunction;

/**
 * A slider that reports its 0..1 fraction as it is dragged and shows a formatted value as its label.
 * {@code onChange} fires on every change (cheap: write the config field); {@code onCommit} fires once when the
 * mouse button is released (save + rebuild).
 */
public final class TraceSlider extends AbstractSliderButton {
	private final DoubleConsumer onChange;
	private final DoubleFunction<String> label;
	private final Runnable onCommit;

	public TraceSlider(int x, int y, int width, int height, double fraction, DoubleConsumer onChange, DoubleFunction<String> label, Runnable onCommit) {
		super(x, y, width, height, Component.empty(), fraction);
		this.onChange = onChange;
		this.label = label;
		this.onCommit = onCommit;
		this.updateMessage();
	}

	@Override
	protected void applyValue() {
		onChange.accept(this.value);
	}

	@Override
	protected void updateMessage() {
		this.setMessage(Component.literal(label.apply(this.value)));
	}

	@Override
	public void onRelease(MouseButtonEvent event) {
		super.onRelease(event);
		if (onCommit != null) onCommit.run();
	}

	@Override
	public boolean keyPressed(KeyEvent event) {
		double before = this.value;
		boolean handled = super.keyPressed(event);
		if (handled && this.value != before && onCommit != null) onCommit.run();
		return handled;
	}
}
