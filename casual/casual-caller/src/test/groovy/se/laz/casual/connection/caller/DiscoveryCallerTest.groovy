/*
 * Copyright (c) 2026, The casual project. All rights reserved.
 *
 * This software is licensed under the MIT license, https://opensource.org/licenses/MIT
 */
package se.laz.casual.connection.caller


import se.laz.casual.api.discovery.DiscoveryReturn
import se.laz.casual.api.queue.QueueDetails
import se.laz.casual.api.service.ServiceDetails
import se.laz.casual.network.ProtocolVersion
import se.laz.casual.network.messages.domain.TransactionType
import spock.lang.Specification

class DiscoveryCallerTest extends Specification
{
    ConnectionFactoryEntryStore connectionFactoryEntryStore
    TransactionLess transactionLess
    DiscoveryCaller discoveryCaller

    def setup()
    {
        connectionFactoryEntryStore = Mock(ConnectionFactoryEntryStore)
        transactionLess = Mock(TransactionLess)
        discoveryCaller = new DiscoveryCaller(connectionFactoryEntryStore, transactionLess)
    }

    def 'Discover require non null'()
    {
        when:
        discoveryCaller.discover(corrid, serviceNames, queueNames)

        then:
        thrown(NullPointerException)

        where:
        corrid || serviceNames || queueNames
        null || null || null
    }

    def 'Discover only if service or queue has size'()
    {
        when:
        discoveryCaller.discover(UUID.randomUUID(), Collections.emptyList(), Collections.emptyList())

        then:
        0 * connectionFactoryEntryStore.get()
    }

    def 'Discover'()
    {
        setup:
        def corrid = UUID.randomUUID()
        def connectionFactoryEntryStore = Mock(ConnectionFactoryEntryStore)
                {
                    get() >> List.of(Mock(ConnectionFactoryEntry), Mock(ConnectionFactoryEntry))
                }
        def transactionLess = Mock(TransactionLess)
                {
                    discover(_, _, _) >> optionalReturn
                }
        def discoveryCaller = new DiscoveryCaller(connectionFactoryEntryStore, transactionLess)

        when:
        def discover = discoveryCaller.discover(corrid,
                List.of("testService1", "testService2"), List.of("testQueue1"))

        then:
        discover.serviceDetails.size() == serviceSize
        discover.queueDetails.size() == queueSize

        where:
        optionalReturn || serviceSize || queueSize
        Optional.empty() || 0 || 0
        Optional.of(DiscoveryReturn.createBuilder()
                .addServiceDetails(ServiceDetails.createBuilder()
                        .withName("testService1").withCategory('S').withTransactionType(TransactionType.ATOMIC)
                        .withTimeout(1000).withHops(0).build())
                .addServiceDetails(ServiceDetails.createBuilder()
                        .withName("testService").withCategory('S').withTransactionType(TransactionType.ATOMIC)
                        .withTimeout(2000).withHops(1).build())
                .addQueueDetails(QueueDetails.createBuilder().withName("testQueue1")
                        .withProtocolVersion(ProtocolVersion.VERSION_1_5).build())
                .build()) || 4 || 2
    }
}
