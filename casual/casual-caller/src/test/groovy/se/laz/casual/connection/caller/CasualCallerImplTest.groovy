/*
 * Copyright (c) 2023 - 2026, The casual project. All rights reserved.
 *
 * This software is licensed under the MIT license, https://opensource.org/licenses/MIT
 */
package se.laz.casual.connection.caller

import jakarta.resource.ResourceException
import jakarta.resource.spi.EISSystemException
import jakarta.transaction.TransactionManager
import se.laz.casual.api.Conversation
import se.laz.casual.api.buffer.CasualBuffer
import se.laz.casual.api.buffer.ServiceReturn
import se.laz.casual.api.buffer.type.JsonBuffer
import se.laz.casual.api.conversation.TpConnectReturn
import se.laz.casual.api.discovery.DiscoveryReturn
import se.laz.casual.api.flags.AtmiFlags
import se.laz.casual.api.flags.ErrorState
import se.laz.casual.api.flags.Flag
import se.laz.casual.api.flags.ServiceReturnState
import se.laz.casual.api.queue.DequeueReturn
import se.laz.casual.api.queue.EnqueueReturn
import se.laz.casual.api.queue.MessageSelector
import se.laz.casual.api.queue.QueueDetails
import se.laz.casual.api.queue.QueueInfo
import se.laz.casual.api.queue.QueueMessage
import se.laz.casual.api.service.ServiceDetails
import se.laz.casual.connection.caller.config.ConfigurationService
import se.laz.casual.connection.caller.conversation.ConversationImpl
import se.laz.casual.connection.caller.services.ServiceRoutes
import se.laz.casual.http.HttpClient
import se.laz.casual.jca.CasualConnection
import se.laz.casual.jca.CasualConnectionFactory
import se.laz.casual.jca.RuntimeInformation
import se.laz.casual.network.ProtocolVersion
import se.laz.casual.network.messages.domain.TransactionType
import spock.lang.Specification

import java.util.concurrent.CompletableFuture

class CasualCallerImplTest extends Specification
{
    ConnectionFactoryLookup lookup
    CasualCallerImpl instance
    ConnectionFactoryEntryStore connectionFactoryProvider
    CasualConnectionFactory fallBackConnectionFactory
    ConnectionFactoryEntry fallBackEntry
    TransactionLess transactionLess
    HttpClient httpClient
    TpCallerFailover tpCallerFailover
    FailoverAlgorithm failoverAlgorithm

    def setup()
    {
        RuntimeInformation.setDomainIsBeingShutdown(false)
        TransactionManager transactionManager = Mock(TransactionManager)
        failoverAlgorithm = new FailoverAlgorithm()
        failoverAlgorithm.setTransactionManager(transactionManager)
        tpCallerFailover = new TpCallerFailover(failoverAlgorithm)
        fallBackConnectionFactory = Mock(CasualConnectionFactory)
        def fallbackConnection = Mock(CasualConnection)
        fallbackConnection.tpcall('does not exist', _, _) >> {
            ServiceReturn<CasualBuffer> serviceReturn = new ServiceReturn<CasualBuffer>(Mock(CasualBuffer), ServiceReturnState.TPFAIL, ErrorState.TPENOENT, 0)
            return serviceReturn
        }
        fallBackConnectionFactory.getConnection() >> fallbackConnection
        def fallbackProducer = Mock(ConnectionFactoryProducer) {
           getConnectionFactory() >> {
              fallbackConnection
           }
           getUniqueName() >> {
              'fallback-jndi'
           }
        }
        fallBackEntry = ConnectionFactoryEntry.of(fallbackProducer)
        lookup = Mock(ConnectionFactoryLookup)
        connectionFactoryProvider = Mock(ConnectionFactoryEntryStore){
            hasConfiguredFactories() >> true
        }
        connectionFactoryProvider.get() >> {
            [fallBackEntry]
        }
        transactionLess = new TransactionLess()
        httpClient = HttpClient.of()
        instance = new CasualCallerImpl(lookup, connectionFactoryProvider, transactionLess, httpClient, ServiceRoutes.of(ConfigurationService.getInstance().getConfiguration()), tpCallerFailover)
        0 * httpClient.request(_,_)
    }

    def cleanup()
    {
        RuntimeInformation.setDomainIsBeingShutdown(false)
    }

    def 'local shutdown rejects a synchronous service call before discovery'()
    {
        given:
        RuntimeInformation.setDomainIsBeingShutdown(true)

        when:
        def result = instance.tpcall('echo', Mock(CasualBuffer), Flag.of(AtmiFlags.NOFLAG))

        then:
        result.errorState == ErrorState.TPENOENT
        0 * lookup.get(_ as String)
    }

    def 'local shutdown rejects an asynchronous service call before discovery'()
    {
        given:
        RuntimeInformation.setDomainIsBeingShutdown(true)

        when:
        def result = instance.tpacall('echo', Mock(CasualBuffer), Flag.of(AtmiFlags.NOFLAG)).join()

        then:
        result.orElseThrow().errorState == ErrorState.TPENOENT
        0 * lookup.get(_ as String)
    }

    def 'local shutdown rejects enqueue before discovery'()
    {
        given:
        RuntimeInformation.setDomainIsBeingShutdown(true)

        when:
        def result = instance.enqueue(QueueInfo.of('orders'), QueueMessage.of(Mock(CasualBuffer)))

        then:
        result.errorState == ErrorState.TPENOENT
        0 * lookup.get(_ as QueueInfo)
    }

    def 'local shutdown rejects dequeue before discovery'()
    {
        given:
        RuntimeInformation.setDomainIsBeingShutdown(true)

        when:
        def result = instance.dequeue(QueueInfo.of('orders'), MessageSelector.of())

        then:
        result.errorState == ErrorState.TPENOENT
        0 * lookup.get(_ as QueueInfo)
    }

    def 'local shutdown prevents queue discovery'()
    {
        given:
        RuntimeInformation.setDomainIsBeingShutdown(true)

        when:
        def exists = instance.queueExists(QueueInfo.of('orders'))

        then:
        !exists
        0 * lookup.get(_ as QueueInfo)
    }

    def 'local shutdown rejects a new conversation before lookup'()
    {
        given:
        RuntimeInformation.setDomainIsBeingShutdown(true)

        when:
        def result = instance.tpconnect('echo', Mock(CasualBuffer), Flag.of(AtmiFlags.TPRECVONLY))

        then:
        result.errorState == ErrorState.TPENOENT
        0 * lookup.get(_ as String)
    }

    def 'construction, no entries found - should throw'()
    {
        given:
        ConnectionFactoryEntryStore provider = Mock(ConnectionFactoryEntryStore)
        provider.get() >> []
        when:
        new CasualCallerImpl(lookup, provider, new TransactionLess(), httpClient, Mock(ServiceRoutes), tpCallerFailover)
        then:
        thrown(CasualCallerException)
    }

    def 'construction succeeds with only a reverse pool awaiting its first domain'()
    {
        given:
        CasualConnectionFactory reverseFactory = Mock(CasualConnectionFactory) {
            isReverse() >> true
            getDomainIds() >> []
        }
        ConnectionFactoryEntry reverseBase = ConnectionFactoryEntry.of(Mock(ConnectionFactoryProducer) {
            getUniqueName() >> 'eis/casualReverse'
            getConnectionFactory() >> reverseFactory
        })
        ConnectionFactoryFinder finder = Mock(ConnectionFactoryFinder) {
            findConnectionFactory(_) >> [reverseBase]
        }
        ConnectionFactoryEntryStore provider = new ConnectionFactoryEntryStore(
                finder, Mock(TopologyChangedHandler), new ConnectionObserverHandler(transactionLess))
        provider.initialize()
        assert provider.get().isEmpty()

        when:
        new CasualCallerImpl(lookup, provider, transactionLess, Mock(HttpClient),
                Mock(ServiceRoutes), tpCallerFailover)

        then:
        noExceptionThrown()
        0 * reverseFactory.getConnection()
        0 * reverseFactory.getConnection(_)
    }

    def 'tpcall fail getting connection from connection factory'()
    {
        given:
        def serviceName = 'echo'
        def connectionFactory = Mock(CasualConnectionFactory)
        connectionFactory.getConnection() >> {
            throw new EISSystemException("oopsie")
        }
        def producer = Mock(ConnectionFactoryProducer){
           getConnectionFactory() >> {
              connectionFactory
           }
           getUniqueName() >> {
              'someJndiName'
           }
        }
        def entries = [ConnectionFactoryEntry.of(producer)]
        lookup.get(serviceName) >> {
            entries
        }
        when:
        instance.tpcall(serviceName, Mock(CasualBuffer), Flag.of(AtmiFlags.NOFLAG))
        then:
        def e = thrown(CasualResourceException)
        e.getCause() instanceof ResourceException
    }

    def 'tpcall fail, TPENOENT - no such service handled'()
    {
        given:
        def serviceName = 'does not exist'
        def connectionFactory = Mock(CasualConnectionFactory)
        connectionFactory.getConnection() >> {
            throw new EISSystemException("oopsie")
        }
        lookup.get(serviceName) >> {
            []
        }
        when:
        ServiceReturn<CasualBuffer> result = instance.tpcall(serviceName, Mock(CasualBuffer), Flag.of(AtmiFlags.NOFLAG))
        then:
        result.errorState == ErrorState.TPENOENT
        result.serviceReturnState == ServiceReturnState.TPFAIL
    }


    def 'tpacall fail getting connection from connection factory'()
    {
        given:
        def serviceName = 'echo'
        def connectionFactory = Mock(CasualConnectionFactory)
        connectionFactory.getConnection() >> {
            throw new EISSystemException("oopsie")
        }
        def producer = Mock(ConnectionFactoryProducer){
           getConnectionFactory() >> {
              connectionFactory
           }
           getUniqueName() >> {
              'someJndiName'
           }
        }
        def entries = [ConnectionFactoryEntry.of(producer)]
        lookup.get(serviceName) >> {
            entries
        }
        when:
        instance.tpacall(serviceName, Mock(CasualBuffer), Flag.of(AtmiFlags.NOFLAG))
        then:
        def e = thrown(CasualResourceException)
        e.getCause() instanceof ResourceException
    }

    def 'tpcall cache has service, but its connection factory is currently invalid'()
    {
        given:
        def serviceName = 'someservice'
        def connectionFactoryEntry = Mock(ConnectionFactoryEntry)
        connectionFactoryEntry.isValid() >> false
        connectionFactoryEntry.isInvalid() >> true
        def entries = [connectionFactoryEntry]
        lookup.get(serviceName) >> {
            entries
        }
        when:
        def reply = instance.tpcall(serviceName, Mock(CasualBuffer), Flag.of(AtmiFlags.NOFLAG))
        then:
        reply.getServiceReturnState() == ServiceReturnState.TPFAIL
        reply.getErrorState() == ErrorState.TPENOENT
    }


    def 'dequeue fail getting connection from connection factory'()
    {
        given:
        def queueInfo = QueueInfo.of("bar.foo")
        def messageSelector = MessageSelector.of()
        def connectionFactory = Mock(CasualConnectionFactory)
        connectionFactory.getConnection() >> {
            throw new EISSystemException("oopsie")
        }
        def producer = Mock(ConnectionFactoryProducer){
           getConnectionFactory() >> {
              connectionFactory
           }
           getUniqueName() >> {
              'someJndiName'
           }
        }
        def entries = Optional.of( ConnectionFactoryEntry.of(producer) )
        lookup.get(queueInfo) >> {
            entries
        }
        when:
        instance.dequeue(queueInfo, messageSelector)
        then:
        def e = thrown(CasualResourceException)
        e.getCause() instanceof ResourceException

    }

    def 'enqueue fail getting connection from connection factory'()
    {
        given:
        def queueInfo = QueueInfo.of("bar.foo")
        def queueMessage = QueueMessage.of(Mock(CasualBuffer))
        def connectionFactory = Mock(CasualConnectionFactory)
        connectionFactory.getConnection() >> {
            throw new EISSystemException("oopsie")
        }
        def producer = Mock(ConnectionFactoryProducer){
           getConnectionFactory() >> {
              connectionFactory
           }
           getUniqueName() >> {
              'someJndiName'
           }
        }
        def entries = Optional.of( ConnectionFactoryEntry.of(producer) )
        lookup.get(queueInfo) >> {
            entries
        }
        when:
        instance.enqueue(queueInfo, queueMessage)
        then:
        def e = thrown(CasualResourceException)
        e.getCause() instanceof ResourceException
    }

    def 'tpcall ok'()
    {
        given:
        def serviceName = 'echo'
        def connectionFactory = Mock(CasualConnectionFactory)
        def serviceReturn = createServiceReturn(Mock(CasualBuffer))
        def callingBuffer = Mock(CasualBuffer)
        def flags = Flag.of(AtmiFlags.NOFLAG)
        connectionFactory.getConnection() >> {
            def connection = Mock(CasualConnection)
            1 * connection.tpcall(serviceName, callingBuffer, flags, _ as UUID) >> serviceReturn
            return connection
        }
        def producer = Mock(ConnectionFactoryProducer){
           getConnectionFactory() >> {
              connectionFactory
           }
           getUniqueName() >> {
              'someJndiName'
           }
        }
        def entries = [ConnectionFactoryEntry.of(producer)]
        lookup.get(serviceName) >> {
            entries
        }
        when:
        def actual = instance.tpcall(serviceName, callingBuffer, flags)
        then:
        actual == serviceReturn
    }

    def 'tpacall ok'()
    {
        given:
        def serviceName = 'echo'
        def connectionFactory = Mock(CasualConnectionFactory)
        def future = new CompletableFuture()
        def callingBuffer = Mock(CasualBuffer)
        def flags = Flag.of(AtmiFlags.NOFLAG)
        connectionFactory.getConnection() >> {
            def connection = Mock(CasualConnection)
            1 * connection.tpacall(serviceName, callingBuffer, flags, _ as UUID) >> future
            return connection
        }
        def producer = Mock(ConnectionFactoryProducer){
           getConnectionFactory() >> {
              connectionFactory
           }
           getUniqueName() >> {
              'someJndiName'
           }
        }
        def entries = [ConnectionFactoryEntry.of(producer)]
        lookup.get(serviceName) >> {
            entries
        }
        when:
        def actual = instance.tpacall(serviceName, callingBuffer, flags)
        then:
        actual == future
    }

    def 'tpcall, in transaction'()
    {
       given:
       TransactionLess transactionLess = Mock(TransactionLess) {
          0 * tpcall(_)
       }
       def caller = new CasualCallerImpl(lookup, connectionFactoryProvider, transactionLess, httpClient, ServiceRoutes.of(ConfigurationService.getInstance().getConfiguration()), Mock(TpCallerFailover))
       when:
       caller.tpcall("foo", Mock(CasualBuffer), Flag.of(AtmiFlags.NOFLAG))
       then:
       noExceptionThrown()
    }

   def 'TPNOTRAN tpcall, no transaction'()
   {
      given:
      TransactionLess transactionLess = Mock(TransactionLess) {
         1 * tpcall(_)
      }
      def caller = new CasualCallerImpl(lookup, connectionFactoryProvider, transactionLess, httpClient, ServiceRoutes.of(ConfigurationService.getInstance().getConfiguration()), Mock(TpCallerFailover))
      when:
      caller.tpcall("foo", Mock(CasualBuffer), Flag.of(AtmiFlags.TPNOTRAN))
      then:
      noExceptionThrown()
   }


   def 'tpacall in transaction'()
   {
      given:
      TransactionLess transactionLess = Mock(TransactionLess) {
         0 * tpacall(_)
      }
      def caller = new CasualCallerImpl(lookup, connectionFactoryProvider, transactionLess, httpClient, Mock(ServiceRoutes), Mock(TpCallerFailover))
      when:
      caller.tpacall("foo", Mock(CasualBuffer), Flag.of(AtmiFlags.NOFLAG))
      then:
      noExceptionThrown()
   }

   def 'TPNOTRAN tpacall no transaction'()
   {
      given:
      TransactionLess transactionLess = Mock(TransactionLess) {
         1 * tpacall(_)
      }
      def caller = new CasualCallerImpl(lookup, connectionFactoryProvider, transactionLess, httpClient, ServiceRoutes.of(ConfigurationService.getInstance().getConfiguration()), Mock(TpCallerFailover))
      when:
      caller.tpacall("foo", Mock(CasualBuffer), Flag.of(AtmiFlags.TPNOTRAN))
      then:
      noExceptionThrown()
   }

   def 'tpconnect ok'()
   {
      given:
      def serviceName = 'echo'
      def connectionFactory = Mock(CasualConnectionFactory)
      def callingBuffer = Mock(CasualBuffer)
      def conversation = Mock(Conversation){
         1 * close()
      }
      def someTpConnectReturn = TpConnectReturn.of(conversation)
      def flags = Flag.of(AtmiFlags.TPRECVONLY)
      connectionFactory.getConnection() >> {
         def connection = Mock(CasualConnection)
         1 * connection.tpconnect(serviceName, callingBuffer, flags) >> someTpConnectReturn
         1 * connection.close()
         return connection
      }
      def producer = Mock(ConnectionFactoryProducer) {
         getConnectionFactory() >> {
            connectionFactory
         }
         getUniqueName() >> {
            'someJndiName'
         }
      }
      def entries = [ConnectionFactoryEntry.of(producer)]
      lookup.get(serviceName) >> {
         entries
      }
      when:
      TpConnectReturn actual
      instance.tpconnect(serviceName, callingBuffer, flags).withCloseable {tpConnectReturn ->
         actual = tpConnectReturn
      }
      ConversationImpl impl = actual.getConversation().get()
      then:
      noExceptionThrown()
      actual.getErrorState() == ErrorState.OK
      impl.conversation == conversation
   }

    def 'enqueue ok'()
    {
        given:
        def queueInfo = QueueInfo.of("bar.foo")
        def queueMessage = QueueMessage.of(Mock(CasualBuffer))
        def connectionFactory = Mock(CasualConnectionFactory)
        def uuid = UUID.randomUUID()
        connectionFactory.getConnection() >> {
            def connection = Mock(CasualConnection)
            1 * connection.enqueue(queueInfo, queueMessage) >> EnqueueReturn.createBuilder().withErrorState(ErrorState.OK).withId(uuid).build()
            return connection
        }
        def producer = Mock(ConnectionFactoryProducer){
           getConnectionFactory() >> {
              connectionFactory
           }
           getUniqueName() >> {
              'someJndiName'
           }
        }
        def entries = Optional.of( ConnectionFactoryEntry.of(producer) )
        lookup.get(queueInfo) >> {
            entries
        }
        when:
        EnqueueReturn actual = instance.enqueue(queueInfo, queueMessage)
        then:
        actual == EnqueueReturn.createBuilder().withErrorState(ErrorState.OK).withId(uuid).build()
    }

    def 'dequeue ok'()
    {
        given:
        def queueInfo = QueueInfo.of("bar.foo")
        def messageSelector = MessageSelector.of()
        def queueMessage = QueueMessage.of(Mock(CasualBuffer))
        def connectionFactory = Mock(CasualConnectionFactory)
        connectionFactory.getConnection() >> {
            def connection = Mock(CasualConnection)
            1 * connection.dequeue(queueInfo, messageSelector) >> DequeueReturn.createBuilder().withErrorState(ErrorState.OK).withQueueMessage(queueMessage).build()
            return connection
        }
        def producer = Mock(ConnectionFactoryProducer){
           getConnectionFactory() >> {
              connectionFactory
           }
           getUniqueName() >> {
              'someJndiName'
           }
        }
        def entries = Optional.of( ConnectionFactoryEntry.of(producer) )
        lookup.get(queueInfo) >> {
            entries
        }
        when:
        def actual = instance.dequeue(queueInfo, messageSelector)
        then:
        actual == DequeueReturn.createBuilder().withErrorState(ErrorState.OK).withQueueMessage(queueMessage).build()
    }

    def 'http call'()
    {
       def serviceName = 'foo'
       def payload = '{"msg":"bazinga"}'
       TransactionLess transactionLess = Mock(TransactionLess) {
          0 * tpcall(_)
       }
       CasualBuffer buffer = Mock(CasualBuffer)
       CasualBuffer replyBuffer= JsonBuffer.of(payload)
       URI uri = new URI('http://somewhere.net/foo')
       ServiceRoutes serviceRoutes = Mock(ServiceRoutes){
          1 * getRoute(serviceName) >> Optional.of(uri)
       }
       ServiceReturn<CasualBuffer> serviceReturn = new ServiceReturn(replyBuffer, ServiceReturnState.TPSUCCESS, ErrorState.OK, 0)
       HttpClient client = Mock(HttpClient){
          1 * request(uri, buffer) >> serviceReturn
       }
       def flags = Flag.of(AtmiFlags.NOFLAG)
        def tpCaller = Mock(TpCallerFailover){
            0 * tpcall(serviceName, buffer, flags, lookup)
        }
       def caller = new CasualCallerImpl(lookup, connectionFactoryProvider, transactionLess, client, serviceRoutes, tpCaller)
       when:
       ServiceReturn<CasualBuffer> response = caller.tpcall(serviceName, buffer, Flag.of(AtmiFlags.NOFLAG))
       then:
       response.getReplyBuffer() == replyBuffer
    }

    def 'discover has all parameters'()
    {
        when:
        instance.discover(corrid, services, queues)

        then:
        thrown(NullPointerException)

        where:
        corrid || services || queues
        null || null || null
        UUID.randomUUID() || null || null
        UUID.randomUUID() || List.of("test") || null
    }

    def 'discover'()
    {
        def corrid = UUID.randomUUID()
        def services = List.of("testService")
        def queues = List.of("testQueue")
        DiscoveryReturn discoveryReturn = DiscoveryReturn.createBuilder()
                .addServiceDetails(ServiceDetails.createBuilder().withName("testService")
                        .withCategory('C').withTransactionType(TransactionType.ATOMIC).build())
                .addQueueDetails(QueueDetails.createBuilder().withName("testQueue")
                        .withProtocolVersion(ProtocolVersion.VERSION_1_5).build())
                .build()

        def lookup = Mock(ConnectionFactoryLookup){
            discover(corrid, services, queues) >> discoveryReturn
        }
        def caller = new CasualCallerImpl(lookup, connectionFactoryProvider, transactionLess, httpClient,
                ServiceRoutes.of(ConfigurationService.getInstance().getConfiguration()), tpCallerFailover)
        when:
        def discover = caller.discover(corrid, services, queues)

        then:
        discover.serviceDetails.size() == 1
        discover.queueDetails.size() == 1
    }

    ServiceReturn<CasualBuffer> createServiceReturn(CasualBuffer casualBuffer)
    {
        new ServiceReturn<CasualBuffer>(casualBuffer, ServiceReturnState.TPSUCCESS, ErrorState.OK, 0)
    }
}
