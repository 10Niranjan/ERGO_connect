package com.ergo.connect.common.validation;

/**
 * "Blank" as a person sees it: also true for no-break and zero-width spaces, control and other format characters, which
 * {@code String.isBlank()} and {@code @NotBlank} let through. One rule for every reason, comment and note.
 */
public final class Blank {

	private Blank() {
	}

	public static boolean is(String value) {
		return value == null || value.codePoints().allMatch(c -> Character.isWhitespace(c) || Character.isSpaceChar(c)
				|| Character.getType(c) == Character.FORMAT || Character.isISOControl(c));
	}

	/**
	 * A one-line text as it is stored: line breaks and tabs become a space, other control characters go (the database
	 * refuses a NUL), trimmed, and null when nothing visible is left.
	 */
	public static String clean(String value) {
		if (value == null) {
			return null;
		}
		String text = value.replaceAll("[\\t\\n\\x0B\\f\\r]+", " ").replaceAll("\\p{Cntrl}", "").strip();
		return is(text) ? null : text;
	}

	/** Like {@link #clean} for a text of several lines: its line breaks and tabs stay. */
	public static String cleanLines(String value) {
		if (value == null) {
			return null;
		}
		String text = value.replace("\r\n", "\n").replaceAll("[\\p{Cntrl}&&[^\\n\\t]]", "").strip();
		return is(text) ? null : text;
	}

}
