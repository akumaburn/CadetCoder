package com.eonmux.cadetcoder.config;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;

/**
 * How a setting the user typed is matched to the setting this build has, and what the user is told
 * when there is none.
 *
 * <p>Stateless, and safe to use from any thread.</p>
 */
final class SettingNames {

    private SettingNames() {
    }

    /**
     * The setting's name as this build spells it, given whatever case the user typed.
     *
     * <p>Reading a setting is case-insensitive ({@code config ui.colortheme} prints the value), so
     * writing one is too: otherwise the tool would answer {@code config ui.colortheme matrix} with
     * "Unknown property ui.colortheme", naming a setting it had just printed. Taken from the
     * section's own fields rather than from a list kept beside them, so it is the same set of names
     * {@code /config} lists and cannot drift from them.</p>
     *
     * @param sectionConfig the section the setting lives in
     * @param property      the name as typed
     * @return the canonical spelling, or {@code property} unchanged when nothing matches, so the
     *         caller still produces its own "unknown property" message
     */
    static String canonical(Object sectionConfig, String property) {
        if (sectionConfig == null || property == null) {
            return property;
        }
        for (Field field : sectionConfig.getClass().getDeclaredFields()) {
            if (!Modifier.isStatic(field.getModifiers()) && field.getName().equalsIgnoreCase(property)) {
                return field.getName();
            }
        }
        return property;
    }

    /**
     * The refusal of a property the section does not have.
     *
     * <p>A property this build used to have is answered with what became of it, because the user
     * did not mistype it and "unknown" would send them looking for a spelling mistake.</p>
     *
     * @param section  the section, as named in the setting
     * @param property the property as typed
     * @param valid    the properties the section does have, as they are listed to the user
     * @return the exception to throw
     */
    static IllegalArgumentException unknown(String section, String property, String valid) {
        String became = RetiredSettings.whatBecameOf(section + "." + property);
        if (became != null) {
            return new IllegalArgumentException(section + "." + property
                    + " is no longer a setting: " + became + ".");
        }
        return new IllegalArgumentException("Unknown property " + section + "." + property
                + ". Valid " + section + " properties: " + valid + ".");
    }
}
