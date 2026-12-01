/*
 * Copyright (c) 2023 - 2026, The casual project. All rights reserved.
 *
 * This software is licensed under the MIT license, https://opensource.org/licenses/MIT
 */
package se.laz.casual.connection.caller;

import jakarta.inject.Inject;
import se.laz.casual.jca.ConnectionObserver;

import java.util.Objects;
import java.util.logging.Level;
import java.util.logging.Logger;

public class ConnectionObserverHandler
{
    private static final Logger LOG = Logger.getLogger(ConnectionObserverHandler.class.getName());
    private final TransactionLess transactionLess;

    @Inject
    public ConnectionObserverHandler(TransactionLess transactionLess)
    {
        this.transactionLess = Objects.requireNonNull(transactionLess, "transactionLess can not be null");
    }

    public void addObserver(ConnectionFactoryEntry connectionFactoryEntry, ConnectionObserver connectionObserver)
    {
        if (connectionFactoryEntry.isInvalid())
        {
            // will be handled when connection is reestablished
            return;
        }
        try
        {
            transactionLess.addConnectionObserver(connectionFactoryEntry, connectionObserver);
        }
        catch (Exception e)
        {
            connectionFactoryEntry.invalidate();
            LOG.log(Level.FINE, e, () -> "Failed registering connection observer for " + connectionFactoryEntry.getJndiName());
        }
    }
}
