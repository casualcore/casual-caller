/*
 * Copyright (c) 2026, The casual project. All rights reserved.
 *
 * This software is licensed under the MIT license, https://opensource.org/licenses/MIT
 */

package se.laz.casual.connection.caller;

import jakarta.inject.Inject;
import se.laz.casual.api.CasualDiscoveryApi;
import se.laz.casual.api.discovery.DiscoveryReturn;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

public class DiscoveryCaller implements CasualDiscoveryApi {

    private final ConnectionFactoryEntryStore connectionFactoryEntryStore;
    private final TransactionLess transactionLess;

    @Inject
    public DiscoveryCaller(ConnectionFactoryEntryStore connectionFactoryEntryStore, TransactionLess transactionLess)
    {
        this.connectionFactoryEntryStore = connectionFactoryEntryStore;
        this.transactionLess = transactionLess;
    }

    @Override
    public DiscoveryReturn discover(UUID corrid, List<String> serviceNames, List<String> queueNames)
    {
        Objects.requireNonNull(corrid, "corrid must be set");
        Objects.requireNonNull(serviceNames, "serviceNames cannot be null");
        Objects.requireNonNull(queueNames, "queueNames cannot be null");
        Map<CacheType, List<String>> items = new EnumMap<>(CacheType.class);
        items.put(CacheType.SERVICE, serviceNames);
        items.put(CacheType.QUEUE, queueNames);
        DiscoveryReturn.Builder builder = DiscoveryReturn.createBuilder();
        if(!serviceNames.isEmpty() || !queueNames.isEmpty())
        {
            connectionFactoryEntryStore.get().forEach(connectionFactoryEntry ->
            {
                Optional<DiscoveryReturn> discover = transactionLess.discover(corrid, connectionFactoryEntry, items);
                if (discover.isPresent())
                {
                    discover.get().getServiceDetails().forEach(builder::addServiceDetails);
                    discover.get().getQueueDetails().forEach(builder::addQueueDetails);
                }
            });
        }
        return builder.build();
    }
}
