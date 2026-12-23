/*
 * Copyright (c) 2021 - 2026, The casual project. All rights reserved.
 *
 * This software is licensed under the MIT license, https://opensource.org/licenses/MIT
 */
package se.laz.casual.connection.caller;

import jakarta.annotation.PreDestroy;
import jakarta.ejb.Remote;
import jakarta.ejb.Stateless;
import jakarta.ejb.TransactionAttribute;
import jakarta.ejb.TransactionAttributeType;
import jakarta.inject.Inject;
import jakarta.resource.ResourceException;
import se.laz.casual.api.buffer.CasualBuffer;
import se.laz.casual.api.buffer.ServiceReturn;
import se.laz.casual.api.buffer.type.ServiceBuffer;
import se.laz.casual.api.conversation.TpConnectReturn;
import se.laz.casual.api.discovery.DiscoveryReturn;
import se.laz.casual.api.flags.AtmiFlags;
import se.laz.casual.api.flags.ErrorState;
import se.laz.casual.api.flags.Flag;
import se.laz.casual.api.flags.ServiceReturnState;
import se.laz.casual.api.queue.DequeueReturn;
import se.laz.casual.api.queue.EnqueueReturn;
import se.laz.casual.api.queue.MessageSelector;
import se.laz.casual.api.queue.QueueInfo;
import se.laz.casual.api.queue.QueueMessage;
import se.laz.casual.api.service.ServiceDetails;
import se.laz.casual.connection.caller.services.ServiceRoutes;
import se.laz.casual.http.HttpClient;
import se.laz.casual.jca.CasualConnection;
import se.laz.casual.jca.RuntimeInformation;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

@Remote(CasualCaller.class)
@Stateless
@TransactionAttribute(TransactionAttributeType.SUPPORTS)
public class CasualCallerImpl implements CasualCaller
{
    private final DiscoveryCaller discoveryCaller;
    private final TpCaller tpCaller;
    private final ConnectionFactoryLookup lookup;
    private final TransactionLess transactionLess;
    private final HttpClient httpClient;
    private final ServiceRoutes serviceRoutes;

    // Needed due to: https://jakarta.ee/specifications/enterprise-beans/4.0/jakarta-enterprise-beans-spec-core-4.0.html#session-bean-class
    public CasualCallerImpl()
    {
        discoveryCaller = null;
        tpCaller = null;
        lookup = null;
        transactionLess = null;
        httpClient = null;
        serviceRoutes = null;
    }

    @Inject
    public CasualCallerImpl(ConnectionFactoryLookup lookup, ConnectionFactoryEntryStore connectionFactoryProvider,
                            TransactionLess transactionLess,
                            HttpClient httpClient, ServiceRoutes serviceRoutes, TpCaller tpCaller, DiscoveryCaller discoveryCaller)
    {
        this.lookup = lookup;
        this.transactionLess = transactionLess;
        this.httpClient = httpClient;
        if (!connectionFactoryProvider.hasConfiguredFactories())
        {
            throw new CasualCallerException("No connection factories available, casual caller is not usable");
        }
        this.serviceRoutes = serviceRoutes;
        this.tpCaller = tpCaller;
        this.discoveryCaller = discoveryCaller;
    }

    @Override
    public ServiceReturn<CasualBuffer> tpcall(String serviceName, CasualBuffer data, Flag<AtmiFlags> flags)
    {
        if (RuntimeInformation.isDomainBeingShutdown())
        {
            return tpenoentReply();
        }
        return serviceRoutes.getRoute(serviceName).map(uri -> httpClient.request(uri, data))
                            .orElseGet(() -> flags.isSet(AtmiFlags.TPNOTRAN) ? transactionLess.tpcall(() -> tpCaller.tpcall(serviceName, data, flags, lookup)) : tpCaller.tpcall(serviceName, data, flags, lookup));
    }

    @Override
    public ServiceReturn<CasualBuffer> tpcall(String s, CasualBuffer casualBuffer, Flag<AtmiFlags> flag, UUID execution)
    {
        throw new UnsupportedOperationException("Casual caller does not support tpcall with execution");
    }

    @Override
    public CompletableFuture<Optional<ServiceReturn<CasualBuffer>>> tpacall(String serviceName, CasualBuffer data, Flag<AtmiFlags> flags)
    {
        if (RuntimeInformation.isDomainBeingShutdown())
        {
            return CompletableFuture.completedFuture(Optional.of(tpenoentReply()));
        }
        return flags.isSet(AtmiFlags.TPNOTRAN) ? transactionLess.tpacall(() -> tpCaller.tpacall(serviceName, data, flags, lookup)) : tpCaller.tpacall(serviceName, data, flags, lookup);
    }

    @Override
    public CompletableFuture<Optional<ServiceReturn<CasualBuffer>>> tpacall(String s, CasualBuffer casualBuffer, Flag<AtmiFlags> flag, UUID uuid)
    {
        throw new UnsupportedOperationException("Casual caller does not support tpacall with execution");
    }

    @Override
    public boolean serviceExists(String serviceName)
    {
        return !lookup.get(serviceName).isEmpty();
    }

    @Override
    public List<ServiceDetails> serviceDetails(String serviceName)
    {
        throw new CasualCallerException("CasualCaller does not support serviceDetails. Please use CasualServiceCaller::serviceDetails to get specific service details.");
    }

    @Override
    public EnqueueReturn enqueue(QueueInfo qinfo, QueueMessage msg)
    {
        if (RuntimeInformation.isDomainBeingShutdown())
        {
            return EnqueueReturn.createBuilder().withErrorState(ErrorState.TPENOENT).build();
        }
        Optional<ConnectionFactoryEntry> entry = lookup.get(qinfo);

        if (!entry.isPresent())
        {
            return EnqueueReturn.createBuilder().withErrorState(ErrorState.TPENOENT).build();
        }

        try(CasualConnection connection = entry.get().getConnectionFactory().getConnection())
        {
            return connection.enqueue(qinfo, msg);
        }
        catch (ResourceException e)
        {
            throw new CasualResourceException(e);
        }
    }

    @Override
    public DequeueReturn dequeue(QueueInfo qinfo, MessageSelector selector)
    {
        if (RuntimeInformation.isDomainBeingShutdown())
        {
            return DequeueReturn.createBuilder().withErrorState(ErrorState.TPENOENT).build();
        }
        Optional<ConnectionFactoryEntry> entry = lookup.get(qinfo);

        if (!entry.isPresent())
        {
            return DequeueReturn.createBuilder().withErrorState(ErrorState.TPENOENT).build();
        }

        try(CasualConnection connection = entry.get().getConnectionFactory().getConnection())
        {
            return connection.dequeue(qinfo, selector);
        }
        catch (ResourceException e)
        {
            throw new CasualResourceException(e);
        }
    }

    @Override
    public boolean queueExists(QueueInfo qinfo)
    {
        if (RuntimeInformation.isDomainBeingShutdown())
        {
            return false;
        }
        return lookup.get(qinfo).isPresent();
    }


    @PreDestroy
    public void cleanup()
    {
        httpClient.close();
    }

    @Override
    public TpConnectReturn tpconnect(String serviceName, Flag<AtmiFlags> flags)
    {
        return tpconnect(serviceName, null, flags);
    }

    @Override
    public TpConnectReturn tpconnect(String serviceName, CasualBuffer data, Flag<AtmiFlags> flags)
    {
        if (RuntimeInformation.isDomainBeingShutdown())
        {
            return TpConnectReturn.of(ErrorState.TPENOENT);
        }
        return flags.isSet(AtmiFlags.TPNOTRAN) ? transactionLess.tpconnect(() -> tpCaller.tpconnect(serviceName, data, flags, lookup)) : tpCaller.tpconnect(serviceName, data, flags, lookup);
    }

    /**
     * Perform discovery on specified service and queue names.
     * @param corrid correlation id
     * @param serviceNames list of service names
     * @param queueNames list of queue names
     * @return DiscoveryReturn all found services and queues
     */
    @Override
    public DiscoveryReturn discover(UUID corrid, List<String> serviceNames, List<String> queueNames) {
        if (RuntimeInformation.isDomainBeingShutdown())
        {
            return DiscoveryReturn.createBuilder().build();
        }
        return discoveryCaller.discover(corrid, serviceNames, queueNames);
    }

    private static ServiceReturn<CasualBuffer> tpenoentReply()
    {
        return new ServiceReturn<>(ServiceBuffer.empty(), ServiceReturnState.TPFAIL, ErrorState.TPENOENT, 0L);
    }
}
