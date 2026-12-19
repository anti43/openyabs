/*
 *  This file is part of YaBS.
 *
 *      YaBS is free software: you can redistribute it and/or modify
 *      it under the terms of the GNU General Public License as published by
 *      the Free Software Foundation, either version 3 of the License, or
 *      (at your option) any later version.
 *
 *      YaBS is distributed in the hope that it will be useful,
 *      but WITHOUT ANY WARRANTY; without even the implied warranty of
 *      MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 *      GNU General Public License for more details.
 *
 *      You should have received a copy of the GNU General Public License
 *      along with YaBS.  If not, see <http://www.gnu.org/licenses/>.
 */
package mpv5.utils.reflection;

import java.lang.reflect.InvocationTargetException;

/**
 * Replacement for the deprecated {@link Class#newInstance()}.
 */
public final class Instantiator {

    private Instantiator() {
    }

    /**
     * Creates a new instance of the given class with its no-argument
     * constructor. Behaves like the deprecated {@link Class#newInstance()}: a
     * missing no-argument constructor is reported as
     * {@link InstantiationException}, and an unchecked exception thrown by the
     * constructor is passed on as is (a checked one is wrapped into an
     * {@link InstantiationException}).
     *
     * @param <T>
     * @param clazz the class to instantiate
     * @return the new instance
     * @throws InstantiationException if the class cannot be instantiated
     * @throws IllegalAccessException if the constructor is not accessible
     */
    public static <T> T newInstance(Class<T> clazz) throws InstantiationException, IllegalAccessException {
        try {
            return clazz.getDeclaredConstructor().newInstance();
        } catch (NoSuchMethodException e) {
            InstantiationException ie = new InstantiationException(clazz.getName());
            ie.initCause(e);
            throw ie;
        } catch (InvocationTargetException e) {
            Throwable cause = e.getCause();
            if (cause instanceof RuntimeException runtimeException) {
                throw runtimeException;
            }
            if (cause instanceof Error error) {
                throw error;
            }
            InstantiationException ie = new InstantiationException(clazz.getName());
            ie.initCause(cause);
            throw ie;
        }
    }
}
