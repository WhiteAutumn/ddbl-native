package dev.autumn.ddblnative

import aws.sdk.kotlin.runtime.auth.credentials.StaticCredentialsProvider
import aws.sdk.kotlin.services.dynamodb.DynamoDbClient
import aws.sdk.kotlin.services.dynamodb.createTable
import aws.sdk.kotlin.services.dynamodb.deleteItem
import aws.sdk.kotlin.services.dynamodb.describeTable
import aws.sdk.kotlin.services.dynamodb.getItem
import aws.sdk.kotlin.services.dynamodb.model.AttributeDefinition
import aws.sdk.kotlin.services.dynamodb.model.AttributeValue
import aws.sdk.kotlin.services.dynamodb.model.BillingMode
import aws.sdk.kotlin.services.dynamodb.model.ConditionalCheckFailedException
import aws.sdk.kotlin.services.dynamodb.model.KeySchemaElement
import aws.sdk.kotlin.services.dynamodb.model.KeyType
import aws.sdk.kotlin.services.dynamodb.model.PutItemRequest
import aws.sdk.kotlin.services.dynamodb.model.ScalarAttributeType
import aws.sdk.kotlin.services.dynamodb.model.StreamSpecification
import aws.sdk.kotlin.services.dynamodb.model.StreamViewType
import aws.sdk.kotlin.services.dynamodb.model.TableStatus
import aws.sdk.kotlin.services.dynamodbstreams.DynamoDbStreamsClient
import aws.sdk.kotlin.services.dynamodbstreams.describeStream
import aws.sdk.kotlin.services.dynamodbstreams.getRecords
import aws.sdk.kotlin.services.dynamodbstreams.getShardIterator
import aws.sdk.kotlin.services.dynamodbstreams.model.ShardIteratorType
import aws.smithy.kotlin.runtime.net.url.Url
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout
import kotlin.system.exitProcess

suspend fun main(args: Array<String>) {
	val (endpoint) = args

	val dynamo = DynamoDbClient {
		region = "us-east-1"
		credentialsProvider = StaticCredentialsProvider {
			accessKeyId = "fakeKeyId"
			secretAccessKey = "fakeSecretAccessKey"
		}

		endpointUrl = Url.parse(endpoint)
	}

	while (true) {
		try {
			dynamo.listTables()
			break
		}
		catch (_: Exception) {
			delay(250)
		}
	}

	val created = dynamo.createTable {
		tableName = "test-table"
		billingMode = BillingMode.PayPerRequest
		streamSpecification = StreamSpecification {
			streamEnabled = true
			streamViewType = StreamViewType.NewAndOldImages
		}

		attributeDefinitions = listOf(
			AttributeDefinition {
				attributeName = "id"
				attributeType = ScalarAttributeType.S
			}
		)
		keySchema = listOf(
			KeySchemaElement {
				attributeName = "id"
				keyType = KeyType.Hash
			}
		)
	}

	while (true) {
		val result = dynamo.describeTable {
			tableName = "test-table"
		}

		if (result.table?.tableStatus == TableStatus.Active) {
			break
		}

		delay(250)
	}

	val putRequest = PutItemRequest {
		tableName = "test-table"
		conditionExpression = "attribute_not_exists(id)"
		item = mapOf(
			"id" to AttributeValue.S("1"),
			"name" to AttributeValue.S("test")
		)
	}

	dynamo.putItem(putRequest)

	try {
		dynamo.putItem(putRequest)
	}
	catch (_: ConditionalCheckFailedException) {
		// The tracing agent needs to see DynamoDB Local serialize the failed write.
	}

	dynamo.getItem {
		tableName = "test-table"
		key = mapOf(
			"id" to AttributeValue.S("1")
		)
	}

	dynamo.deleteItem {
		tableName = "test-table"
		key = mapOf(
			"id" to AttributeValue.S("1")
		)
	}

	val streams = DynamoDbStreamsClient {
		region = dynamo.config.region
		credentialsProvider = dynamo.config.credentialsProvider
		endpointUrl = dynamo.config.endpointUrl
	}

	val stream = streams.describeStream { streamArn = created.tableDescription?.latestStreamArn!! }
	val shard = stream.streamDescription?.shards.orEmpty().first()
	val iterator = streams.getShardIterator {
		streamArn = created.tableDescription?.latestStreamArn!!
		shardId = shard.shardId
		shardIteratorType = ShardIteratorType.TrimHorizon
	}

	withTimeout(10_000) {
		var nextIterator = iterator.shardIterator
		while (nextIterator != null) {
			val page = streams.getRecords { shardIterator = nextIterator }
			if (!page.records.isNullOrEmpty()) {
				break
			}

			nextIterator = page.nextShardIterator
			delay(250)
		}
	}

	exitProcess(0)
}
