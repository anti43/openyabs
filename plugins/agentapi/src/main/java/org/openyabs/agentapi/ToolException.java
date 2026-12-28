/*
 This file is part of YaBS.

 YaBS is free software: you can redistribute it and/or modify
 it under the terms of the GNU General Public License as published by
 the Free Software Foundation, either version 3 of the License, or
 (at your option) any later version.

 YaBS is distributed in the hope that it will be useful,
 but WITHOUT ANY WARRANTY; without even the implied warranty of
 MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 GNU General Public License for more details.

 You should have received a copy of the GNU General Public License
 along with YaBS.  If not, see <http://www.gnu.org/licenses/>.
 */
package org.openyabs.agentapi;

/**
 * A request that is not carried out: the message goes to the agent and says
 * what to do instead
 */
public final class ToolException extends Exception {

    private static final long serialVersionUID = 1L;

    /**
     * Why a request was refused; also the HTTP status of the REST interface
     */
    public enum Reason {
        INVALID(400), FORBIDDEN(403), NOT_FOUND(404), CONFLICT(409), FAILED(500);

        public final int status;

        Reason(int status) {
            this.status = status;
        }
    }

    public final Reason reason;

    public ToolException(Reason reason, String message) {
        super(message);
        this.reason = reason;
    }

    static ToolException invalid(String message) {
        return new ToolException(Reason.INVALID, message);
    }

    static ToolException conflict(String message) {
        return new ToolException(Reason.CONFLICT, message);
    }
}
