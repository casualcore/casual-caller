/*
 * Copyright (c) 2026, The casual project. All rights reserved.
 *
 * This software is licensed under the MIT license, https://opensource.org/licenses/MIT
 */
package se.laz.casual.connection.caller

import jakarta.resource.ResourceException
import jakarta.transaction.Transactional
import se.laz.casual.jca.CasualConnection
import se.laz.casual.jca.CasualConnectionFactory
import se.laz.casual.jca.ConnectionObserver
import spock.lang.Specification

class ConnectionObserverHandlerTest extends Specification
{
    def 'addObserver registers observer via TransactionLess and closes connection'()
    {
        given:
        TransactionLess transactionLess = Spy(TransactionLess)
        CasualConnection connection = Mock(CasualConnection)
        CasualConnectionFactory factory = Mock(CasualConnectionFactory)
        ConnectionFactoryEntry entry = entryFor(factory)
        ConnectionObserver observer = Mock(ConnectionObserver)
        ConnectionObserverHandler handler = new ConnectionObserverHandler(transactionLess)

        when:
        handler.addObserver(entry, observer)

        then:
        1 * transactionLess.addConnectionObserver(entry, observer)
        1 * factory.getConnection() >> connection
        1 * connection.addConnectionObserver(observer)
        1 * connection.close()
        entry.isValid()
    }

    def 'TransactionLess.addConnectionObserver is annotated with NOT_SUPPORTED'()
    {
        when:
        Transactional transactional = TransactionLess.getMethod('addConnectionObserver', ConnectionFactoryEntry, ConnectionObserver)
                .getAnnotation(Transactional)

        then:
        transactional != null
        transactional.value() == Transactional.TxType.NOT_SUPPORTED
    }

    def 'allocation failure invalidates the entry'()
    {
        given:
        CasualConnectionFactory factory = Mock(CasualConnectionFactory)
        ConnectionFactoryEntry entry = entryFor(factory)
        ConnectionObserver observer = Mock(ConnectionObserver)
        ConnectionObserverHandler handler = new ConnectionObserverHandler(new TransactionLess())

        when:
        handler.addObserver(entry, observer)

        then:
        1 * factory.getConnection() >> {
            throw new ResourceException('Connection unavailable')
        }
        noExceptionThrown()
        entry.isInvalid()
    }

    def 'invalid entry skips observer registration without allocating'()
    {
        given:
        TransactionLess transactionLess = Mock(TransactionLess)
        CasualConnectionFactory factory = Mock(CasualConnectionFactory)
        ConnectionFactoryEntry entry = entryFor(factory)
        entry.invalidate()
        ConnectionObserverHandler handler = new ConnectionObserverHandler(transactionLess)

        when:
        handler.addObserver(entry, Mock(ConnectionObserver))

        then:
        0 * transactionLess.addConnectionObserver(*_)
        0 * factory.getConnection()
        entry.isInvalid()
    }

    private ConnectionFactoryEntry entryFor(CasualConnectionFactory factory)
    {
        ConnectionFactoryEntry.of(Mock(ConnectionFactoryProducer) {
            getUniqueName() >> 'eis/reverse[domain-a]'
            getConnectionFactory() >> factory
        })
    }
}
