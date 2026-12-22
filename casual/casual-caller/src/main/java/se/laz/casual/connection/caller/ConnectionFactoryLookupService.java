/*
 * Copyright (c) 2017 - 2021, The casual project. All rights reserved.
 *
 * This software is licensed under the MIT license, https://opensource.org/licenses/MIT
 */

package se.laz.casual.connection.caller;

import jakarta.inject.Inject;
import se.laz.casual.api.discovery.DiscoveryReturn;
import se.laz.casual.api.queue.QueueInfo;

import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

public class ConnectionFactoryLookupService implements ConnectionFactoryLookup
{
    private ConnectionFactoryEntryStore connectionFactoryProvider;
    private Cache cache;
    private Lookup lookup;
    private TransactionLess transactionLess;

    @Inject
    public ConnectionFactoryLookupService(ConnectionFactoryEntryStore connectionFactoryProvider, Cache cache, Lookup lookup,
                                          TransactionLess transactionLess)
    {
        this.connectionFactoryProvider = connectionFactoryProvider;
        this.cache = cache;
        this.lookup = lookup;
        this.transactionLess = transactionLess;
    }

    @Override
    public Optional<ConnectionFactoryEntry> get(QueueInfo qinfo)
    {
        Objects.requireNonNull(qinfo, "qinfo can not be null");
        Optional<ConnectionFactoryEntry> cachedEntry = cache.getSingle(qinfo);
        if (cachedEntry.isPresent())
        {
            return cachedEntry;
        }
        List<ConnectionFactoryEntry> newEntries = lookup.find(qinfo, connectionFactoryProvider.get(), transactionLess);
        if (!newEntries.isEmpty())
        {
            cache.store(qinfo, newEntries);
        }
        return cache.getSingle(qinfo);
    }

    @Override
    public List<ConnectionFactoryEntry> get(String serviceName)
    {
        Objects.requireNonNull(serviceName, "serviceName can not be null");
        List<ConnectionFactoryEntry> possibleConnectionFactories = connectionFactoryProvider.get();
        ConnectionFactoriesByPriority cachedEntries = cache.get(serviceName);
        if (cachedEntries.hasPrioritizedEntries() && cachedEntries.hasCheckedAllValid(possibleConnectionFactories))
        {
            // Using cached entries and no further discovery is appropriate
            return cachedEntries.randomizeWithPriority();
        }

        // Services by lookup. Only lookup against previously unresolved connection factories.
        ConnectionFactoriesByPriority newEntries = lookup.find(serviceName, possibleConnectionFactories
                .stream()
                .filter(entry -> !cachedEntries.isResolved(entry.getJndiName()))
                .toList(), transactionLess);
        if (newEntries.hasPrioritizedEntries() || newEntries.containsCheckedConnectionFactories())
        {
            cache.store(serviceName, newEntries);
        }

        // If we only have a bunch of invalid connection-factories to report it should be done so,
        // because a different error may be reported depending on if the service has no known backend
        // or if none of the known backends are available
        ConnectionFactoriesByPriority latestEntries = cache.get(serviceName);
        return latestEntries.hasPrioritizedEntries()
                ? latestEntries.randomizeWithPriority()
                : Collections.emptyList();
    }

    /**
     * Do discovery on specified services and queues on all connections. Discovery will be
     * performed regardless of servce/queue already exists in local cache.
     * Updates local cache with the discovery information.
     * @param corrid correlation id
     * @param serviceNames list of service names
     * @param queueNames list of queue names
     * @return Service and Queue details
     */
    @Override
    public DiscoveryReturn discover(UUID corrid, List<String> serviceNames, List<String> queueNames)
    {
        DiscoveryReturn.Builder builder = DiscoveryReturn.createBuilder();
        connectionFactoryProvider.get().forEach(connectionFactoryEntry ->
        {
            Map<CacheType, List<String>> items = new HashMap<>();
            items.put(CacheType.SERVICE, serviceNames);
            items.put(CacheType.QUEUE, queueNames);
            Optional<DiscoveryReturn> discover = transactionLess.discover(corrid, connectionFactoryEntry, items);
            if (discover.isPresent())
            {
                discover.get().getServiceDetails().forEach(builder::addServiceDetails);
                discover.get().getQueueDetails().forEach(builder::addQueueDetails);
                cache.repopulate(discover.get(), connectionFactoryEntry);
            }
        });
        return builder.build();
    }

    @Override
    public void removeFromServiceCache(String serviceName)
    {
        cache.removeService(serviceName);
    }
}
